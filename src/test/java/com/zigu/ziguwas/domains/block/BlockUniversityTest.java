package com.zigu.ziguwas.domains.block;

import com.zigu.ziguwas.domains.block.entity.Block;
import com.zigu.ziguwas.domains.block.repository.BlockRepository;
import com.zigu.ziguwas.domains.block.service.BlockService;
import com.zigu.ziguwas.domains.university.entity.University;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.domains.user.repository.UserRepository;
import com.zigu.ziguwas.exception.CustomException;
import com.zigu.ziguwas.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** B-03: 차단은 같은 대학 사용자끼리만. 다른 대학이면 존재 여부를 숨기려고 USER_NOT_FOUND(404). */
class BlockUniversityTest {

    BlockRepository blockRepository = mock(BlockRepository.class);
    UserRepository userRepository = mock(UserRepository.class);
    BlockService blockService = new BlockService(blockRepository, userRepository);

    private User userOf(Long id, Long univId) {
        User user = User.builder().id(id).email(id + "@x.ac.kr").nickname("u" + id).password("p")
                .univ(new University(univId, "대학" + univId, "x" + univId + ".ac.kr")).build();
        when(userRepository.findById(id)).thenReturn(Optional.of(user));
        return user;
    }

    @Test
    void 다른_대학_사용자는_차단할_수_없고_없는_사용자와_같은_응답() {
        userOf(1L, 10L);
        userOf(2L, 20L);

        CustomException e = assertThrows(CustomException.class, () -> blockService.blockUser(1L, 2L));

        assertEquals(ErrorCode.USER_NOT_FOUND, e.getErrorCode());
        verify(blockRepository, never()).save(any(Block.class));
    }

    @Test
    void 같은_대학_사용자는_차단된다() {
        userOf(1L, 10L);
        userOf(3L, 10L);

        blockService.blockUser(1L, 3L);

        verify(blockRepository).save(any(Block.class));
    }
}
