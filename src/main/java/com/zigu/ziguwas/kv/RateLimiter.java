package com.zigu.ziguwas.kv;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 키별 요청 횟수 제한. 처음 센 시각부터 windowMs 동안의 횟수를 kv_entry 에 "횟수:시작시각(ms)" 로 담는다. (창이 끝나면 처음부터 다시)
 *
 * 확인과 기록을 같은 잠금 안에서 하므로, 같은 순간에 여러 번 요청해도 한도를 넘어 통과하지 않는다.
 * 잠금은 고정된 개수를 키 해시로 나눠 쓴다(키마다 만들면 아무 키나 보내 메모리를 늘릴 수 있다).
 * ponytail: JVM 안에서만 막는 잠금이라 서버 1대 전제다. 서버를 여러 대로 늘리면 횟수를 DB 에서 한 문장 upsert(…RETURNING)로 센다.
 */
@Component
@RequiredArgsConstructor
public class RateLimiter {

    private static final int LOCK_STRIPES = 64;
    private final Object[] locks = createLocks();

    private final KeyValueService keyValueService;

    private static Object[] createLocks() {
        Object[] locks = new Object[LOCK_STRIPES];
        for (int i = 0; i < LOCK_STRIPES; i++) {
            locks[i] = new Object();
        }
        return locks;
    }

    private Object lockFor(String key) {
        return locks[Math.floorMod(key.hashCode(), LOCK_STRIPES)];
    }

    /**
     * 한도 안이면 횟수를 1 올리고 true, 이미 한도에 닿았으면 올리지 않고 false
     */
    public boolean tryAcquire(String key, int limit, long windowMs) {
        synchronized (lockFor(key)) {
            long now = System.currentTimeMillis();
            long[] state = read(key, windowMs, now);
            if (state[0] >= limit) {
                return false;
            }
            write(key, state, windowMs, now);
            return true;
        }
    }

    /**
     * 횟수를 1 올리고 올린 뒤의 횟수를 돌려준다
     */
    public int increment(String key, long windowMs) {
        synchronized (lockFor(key)) {
            long now = System.currentTimeMillis();
            return write(key, read(key, windowMs, now), windowMs, now);
        }
    }

    /**
     * 지금 창의 횟수 (올리지 않고 읽기만 한다)
     */
    public int count(String key, long windowMs) {
        return (int) read(key, windowMs, System.currentTimeMillis())[0];
    }

    public void reset(String key) {
        synchronized (lockFor(key)) {
            keyValueService.deleteData(key);
        }
    }

    /**
     * 지금 창의 {횟수, 시작 시각(ms)}. 기록이 없거나 창이 이미 끝났으면(만료 직전에 읽힌 경우) {0, now}
     */
    private long[] read(String key, long windowMs, long now) {
        String record = keyValueService.getData(key);

        if (record != null) {
            String[] parts = record.split(":");
            long startedAt = Long.parseLong(parts[1]);
            if (now - startedAt < windowMs) {
                return new long[]{Integer.parseInt(parts[0]), startedAt};
            }
        }
        return new long[]{0, now};
    }

    // read 와 같은 now 로 남은 시간을 재므로 방금 쓴 기록이 곧바로 만료되는 일(남은 시간 0 이하)이 없다.
    private int write(String key, long[] state, long windowMs, long now) {
        int count = (int) state[0] + 1;
        keyValueService.setDataExpire(key, count + ":" + state[1], windowMs - (now - state[1]));
        return count;
    }
}
