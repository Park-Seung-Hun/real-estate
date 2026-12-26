package estate.support;

import java.io.IOException;
import java.io.UncheckedIOException;

import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.ClassPathResource;

/** 환경 변수와 테스트 속성 없이 application.yml만으로 자리표시자를 푼다. 테스트 속성이 덮은 설정의 기본값을 볼 때 쓴다. */
public final class ApplicationYml {

    private ApplicationYml() {
    }

    public static String resolve(String text) {
        MutablePropertySources sources = new MutablePropertySources();
        try {
            new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"))
                    .forEach(sources::addLast);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new PropertySourcesPropertyResolver(sources).resolvePlaceholders(text);
    }
}
