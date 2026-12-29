package com.transio.storage;

import io.minio.MinioClient;
import jakarta.servlet.MultipartConfigElement;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.MultipartConfigFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(StorageProperties.class)
class StorageConfig {
    @Bean
    MinioClient minioClient(@Value("${transio.storage.endpoint}") String endpoint,
            @Value("${transio.storage.access-key}") String key,
            @Value("${transio.storage.secret-key}") String secret) {
        var http = new OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS)
                .followRedirects(false).followSslRedirects(false).build();
        return MinioClient.builder().endpoint(endpoint).credentials(key, secret).httpClient(http).build();
    }

    @Bean
    MultipartConfigElement multipartConfigElement(StorageProperties settings) {
        var factory = new MultipartConfigFactory();
        factory.setMaxFileSize(DataSize.ofBytes(settings.maxBytes()));
        factory.setMaxRequestSize(DataSize.ofBytes(settings.maxBytes() + 65_536));
        factory.setFileSizeThreshold(DataSize.ofBytes(0));
        return factory.createMultipartConfig();
    }
}
