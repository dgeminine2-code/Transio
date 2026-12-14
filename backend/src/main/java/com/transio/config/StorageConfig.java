package com.transio.config;
import io.minio.MinioClient;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
@Configuration
public class StorageConfig {
 @Bean
 MinioClient minioClient(
     @Value("${transio.storage.endpoint}") String endpoint,
     @Value("${transio.storage.access-key}") String key,
     @Value("${transio.storage.secret-key}") String secret) {
  var http = new OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build();
  return MinioClient.builder().endpoint(endpoint).credentials(key, secret).httpClient(http).build();
 }
}
