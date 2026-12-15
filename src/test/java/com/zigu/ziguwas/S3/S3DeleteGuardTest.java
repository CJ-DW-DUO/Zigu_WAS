package com.zigu.ziguwas.S3;

import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.model.DeleteObjectRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.URL;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** B-02: 삭제 전에 이 버킷에 우리가 올린 파일의 주소인지 확인한다. */
class S3DeleteGuardTest {

    static final String UUID_NAME = "0b9f2c3e-7d41-4a6b-9c1d-2e8f5a7b6c01.png";
    static final String MY_URL = "https://my-bucket.s3.ap-northeast-2.amazonaws.com/" + UUID_NAME;

    AmazonS3 amazonS3 = mock(AmazonS3.class);
    S3Service s3Service = new S3Service(amazonS3);

    @BeforeEach
    void setUp() throws Exception {
        ReflectionTestUtils.setField(s3Service, "bucket", "my-bucket");
        // 실제 SDK 처럼 버킷과 key 로 주소를 만든다
        when(amazonS3.getUrl(eq("my-bucket"), anyString())).thenAnswer(i ->
                new URL("https://my-bucket.s3.ap-northeast-2.amazonaws.com/" + i.getArgument(1)));
    }

    @Test
    void 이_버킷의_업로드_파일_주소면_삭제한다() {
        s3Service.deleteFile(MY_URL);

        verify(amazonS3).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void 다른_버킷_주소는_삭제하지_않는다() {
        s3Service.deleteFile("https://other-bucket.s3.ap-northeast-2.amazonaws.com/" + UUID_NAME);

        verify(amazonS3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void 외부_사이트_주소는_삭제하지_않는다() {
        s3Service.deleteFile("https://evil.example/" + UUID_NAME);
        s3Service.deleteFile("https://evil.example/my-bucket.s3.ap-northeast-2.amazonaws.com/" + UUID_NAME);

        verify(amazonS3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void 업로드_때_만드는_형식이_아닌_파일명은_삭제하지_않는다() {
        for (String name : new String[]{"secret.png", "chat/room1.png", "../" + UUID_NAME, "0b9f2c3e-7d41-4a6b-9c1d-2e8f5a7b6c01", "x.png"}) {
            s3Service.deleteFile("https://my-bucket.s3.ap-northeast-2.amazonaws.com/" + name);
        }

        verify(amazonS3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void 하위_경로가_붙은_주소는_삭제하지_않는다() {
        s3Service.deleteFile("https://my-bucket.s3.ap-northeast-2.amazonaws.com/private/" + UUID_NAME);

        verify(amazonS3, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void 주소가_없으면_아무것도_하지_않는다() {
        s3Service.deleteFile(null);
        s3Service.deleteFile("");

        verify(amazonS3, never()).deleteObject(any(DeleteObjectRequest.class));
    }
}
