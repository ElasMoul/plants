package com.plantpal.shared.config;

import com.cloudinary.Cloudinary;
import com.plantpal.shared.storage.CloudinaryFileStorageService;
import com.plantpal.shared.storage.S3FileStorageService;
import java.net.URI;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

@Configuration
public class StorageConfig implements WebMvcConfigurer {

  @Value("${app.storage.local-path:/tmp/plantpal/photos}")
  private String localPath;

  @Override
  public void addResourceHandlers(ResourceHandlerRegistry registry) {
    String resourceLocation = Paths.get(localPath).toUri().toString();
    registry.addResourceHandler("/photos/**").addResourceLocations(resourceLocation);
  }

  /**
   * Assembles the Cloudinary-backed store here (rather than {@code @Service} on the class) so the
   * service keeps a single mock-friendly constructor — a second {@code @Value} constructor left
   * Spring unable to instantiate the bean at all ("No default constructor found"). Fail-fast on a
   * missing CLOUDINARY_URL beats 500ing on the first photo upload. Only for deployments that still
   * store photos in Cloudinary; the EU target is {@code app.storage.type=s3}.
   */
  @Bean
  @ConditionalOnProperty(name = "app.storage.type", havingValue = "cloudinary")
  public CloudinaryFileStorageService cloudinaryFileStorageService(
      @Value("${app.storage.cloudinary-url:${CLOUDINARY_URL:}}") String cloudinaryUrl,
      RedisTemplate<String, byte[]> byteRedisTemplate,
      StringRedisTemplate stringRedisTemplate) {
    if (cloudinaryUrl == null || cloudinaryUrl.isBlank()) {
      throw new IllegalStateException(
          "app.storage.type=cloudinary but CLOUDINARY_URL is not set "
              + "(expected cloudinary://api_key:api_secret@cloud_name)");
    }
    Cloudinary cloudinary = new Cloudinary(cloudinaryUrl);
    RestClient deliveryClient =
        RestClient.builder()
            .baseUrl("https://res.cloudinary.com/" + cloudinary.config.cloudName + "/image/upload/")
            .build();
    return new CloudinaryFileStorageService(
        cloudinary, deliveryClient, byteRedisTemplate, stringRedisTemplate);
  }

  /**
   * S3-compatible store (e.g. OVH Object Storage, EU region). Fail-fast when any S3_* setting is
   * missing; no fallback to another store.
   */
  @Bean
  @ConditionalOnProperty(name = "app.storage.type", havingValue = "s3")
  public S3FileStorageService s3FileStorageService(
      @Value("${app.storage.s3.endpoint:}") String endpoint,
      @Value("${app.storage.s3.region:}") String region,
      @Value("${app.storage.s3.bucket:}") String bucket,
      @Value("${app.storage.s3.access-key:}") String accessKey,
      @Value("${app.storage.s3.secret-key:}") String secretKey,
      RedisTemplate<String, byte[]> byteRedisTemplate,
      StringRedisTemplate stringRedisTemplate) {
    requireS3Settings(endpoint, region, bucket, accessKey, secretKey);
    S3Client client =
        S3Client.builder()
            .endpointOverride(URI.create(endpoint))
            .region(Region.of(region))
            .credentialsProvider(
                StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
            .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
            .build();
    return new S3FileStorageService(client, bucket, byteRedisTemplate, stringRedisTemplate);
  }

  static void requireS3Settings(
      String endpoint, String region, String bucket, String accessKey, String secretKey) {
    List<String> missing = new ArrayList<>();
    if (isBlank(endpoint)) {
      missing.add("S3_ENDPOINT");
    }
    if (isBlank(region)) {
      missing.add("S3_REGION");
    }
    if (isBlank(bucket)) {
      missing.add("S3_BUCKET");
    }
    if (isBlank(accessKey)) {
      missing.add("S3_ACCESS_KEY");
    }
    if (isBlank(secretKey)) {
      missing.add("S3_SECRET_KEY");
    }
    if (!missing.isEmpty()) {
      throw new IllegalStateException(
          "app.storage.type=s3 but these settings are not set: " + String.join(", ", missing));
    }
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
