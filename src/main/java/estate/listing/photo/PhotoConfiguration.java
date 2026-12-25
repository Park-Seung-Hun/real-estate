package estate.listing.photo;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 사진 파일 저장소 빈. S3Client는 어댑터가 가지고 닫는다(빈으로 두면 원본 응답 저장소의 주입과 겹친다). */
@Configuration(proxyBeanMethods = false)
public class PhotoConfiguration {

    @Bean
    PhotoStore photoStore(PhotoProperties properties) {
        return new S3PhotoStore(properties);
    }
}
