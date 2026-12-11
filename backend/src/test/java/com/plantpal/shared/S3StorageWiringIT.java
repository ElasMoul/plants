package com.plantpal.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.plantpal.AbstractIntegrationTest;
import com.plantpal.shared.storage.FileStorageService;
import com.plantpal.shared.storage.LocalFileStorageService;
import com.plantpal.shared.storage.S3FileStorageService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;

/**
 * Boots the full context with {@code app.storage.type=s3} and dummy settings; no S3 call is made.
 */
@TestPropertySource(
    properties = {
      "app.storage.type=s3",
      "app.storage.s3.endpoint=https://s3.example.invalid",
      "app.storage.s3.region=gra",
      "app.storage.s3.bucket=test-bucket",
      "app.storage.s3.access-key=key",
      "app.storage.s3.secret-key=secret"
    })
@DisplayName("S3 storage wiring — Integration Test")
class S3StorageWiringIT extends AbstractIntegrationTest {

  @Autowired private ApplicationContext context;
  @Autowired private FileStorageService fileStorageService;

  @Test
  @DisplayName("storage.type=s3 boots the context with exactly the S3 impl")
  void s3ModeWiresTheS3Impl() {
    assertThat(fileStorageService).isInstanceOf(S3FileStorageService.class);
    assertThat(context.getBeanNamesForType(LocalFileStorageService.class)).isEmpty();
    assertThat(context.getBeanNamesForType(FileStorageService.class)).hasSize(1);
  }
}
