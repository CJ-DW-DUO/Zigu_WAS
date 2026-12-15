package com.zigu.ziguwas.kv;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** KeyValueService 를 DB 없이 쓰는 테스트용 메모리판. 만료는 흉내 내지 않는다(만료는 DB 쿼리의 몫). */
public class MemoryKv extends KeyValueService {

    public final Map<String, String> map = new ConcurrentHashMap<>();
    public final java.util.concurrent.atomic.AtomicInteger gets = new java.util.concurrent.atomic.AtomicInteger();
    public volatile long lastDuration;

    public MemoryKv() {
        super(null);
    }

    @Override
    public void setDataExpire(String key, String value, long duration) {
        lastDuration = duration;
        map.put(key, value);
    }

    @Override
    public String getData(String key) {
        gets.incrementAndGet();
        return map.get(key);
    }

    @Override
    public void deleteData(String key) {
        map.remove(key);
    }
}
