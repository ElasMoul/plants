package com.plantpal.shared.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.plantpal.shared.exception.PlantPalException;
import com.plantpal.shared.exception.ResourceNotFoundException;
import com.plantpal.shared.storage.S3FileStorageService;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockMultipartFile;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@ExtendWith(MockitoExtension.class)
@DisplayName("S3FileStorageService — Unit Tests")
class S3FileStorageServiceTest {

  private static final String BUCKET = "test-bucket";

  @Mock private S3Client s3Client;
  @Mock private RedisTemplate<String, byte[]> byteRedisTemplate;
  @Mock private ValueOperations<String, byte[]> byteValueOps;
  @Mock private StringRedisTemplate stringRedisTemplate;
  @Mock private ValueOperations<String, String> stringValueOps;

  private S3FileStorageService service;

  @BeforeEach
  void setUp() {
    service = new S3FileStorageService(s3Client, BUCKET, byteRedisTemplate, stringRedisTemplate);
  }

  private MockMultipartFile photo(byte[] bytes) {
    return new MockMultipartFile("image", "plant.PNG", "image/png", bytes);
  }

  @Nested
  @DisplayName("savePhoto()")
  class SavePhoto {

    @Test
    @DisplayName("first upload puts a private object, caches bytes and hash, returns /photos URL")
    void firstUpload() {
      when(stringRedisTemplate.opsForValue()).thenReturn(stringValueOps);
      when(byteRedisTemplate.opsForValue()).thenReturn(byteValueOps);
      when(stringValueOps.get(any())).thenReturn(null);

      String url = service.savePhoto(photo(new byte[] {1, 2, 3}));

      assertThat(url).matches("/photos/[0-9a-f-]{36}\\.png");
      String uuid = url.substring("/photos/".length(), url.lastIndexOf('.'));
      ArgumentCaptor<PutObjectRequest> req = ArgumentCaptor.forClass(PutObjectRequest.class);
      verify(s3Client).putObject(req.capture(), any(RequestBody.class));
      assertThat(req.getValue().bucket()).isEqualTo(BUCKET);
      assertThat(req.getValue().key()).isEqualTo("plantpal/" + uuid + ".png");
      assertThat(req.getValue().contentType()).isEqualTo("image/png");
      assertThat(req.getValue().acl()).isNull();
      verify(byteValueOps).set(eq("photo:" + uuid), eq(new byte[] {1, 2, 3}), any(Duration.class));
      verify(stringValueOps).set(any(), eq(url), eq(Duration.ofDays(30)));
    }

    @Test
    @DisplayName("dedup hit returns the existing URL without any S3 call")
    void dedupHit() {
      when(stringRedisTemplate.opsForValue()).thenReturn(stringValueOps);
      when(stringValueOps.get(any())).thenReturn("/photos/existing.png");

      assertThat(service.savePhoto(photo(new byte[] {9}))).isEqualTo("/photos/existing.png");

      verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    @DisplayName("S3 failure surfaces as a 500 PlantPalException")
    void failure() {
      when(stringRedisTemplate.opsForValue()).thenReturn(stringValueOps);
      when(stringValueOps.get(any())).thenReturn(null);
      when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
          .thenThrow(AwsServiceException.builder().message("boom").build());

      MockMultipartFile upload = photo(new byte[] {1});
      assertThatThrownBy(() -> service.savePhoto(upload)).isInstanceOf(PlantPalException.class);
    }
  }

  @Nested
  @DisplayName("loadPhotoBytes()")
  class LoadPhotoBytes {

    @Test
    @DisplayName("cache hit returns Redis bytes without touching S3")
    void cacheHit() {
      when(byteRedisTemplate.opsForValue()).thenReturn(byteValueOps);
      when(byteValueOps.get("photo:abc")).thenReturn(new byte[] {5});

      assertThat(service.loadPhotoBytes("/photos/abc.jpg")).containsExactly(5);

      verify(s3Client, never()).getObjectAsBytes(any(GetObjectRequest.class));
    }

    @Test
    @DisplayName("cache miss fetches from S3 and repopulates the cache")
    void cacheMiss() {
      when(byteRedisTemplate.opsForValue()).thenReturn(byteValueOps);
      when(byteValueOps.get("photo:abc")).thenReturn(null);
      when(s3Client.getObjectAsBytes(any(GetObjectRequest.class)))
          .thenReturn(
              ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), new byte[] {7}));

      assertThat(service.loadPhotoBytes("/photos/abc.jpg")).containsExactly(7);

      ArgumentCaptor<GetObjectRequest> req = ArgumentCaptor.forClass(GetObjectRequest.class);
      verify(s3Client).getObjectAsBytes(req.capture());
      assertThat(req.getValue().key()).isEqualTo("plantpal/abc.jpg");
      verify(byteValueOps).set("photo:abc", new byte[] {7}, Duration.ofDays(30));
    }

    @Test
    @DisplayName("missing object maps to ResourceNotFoundException")
    void notFound() {
      when(byteRedisTemplate.opsForValue()).thenReturn(byteValueOps);
      when(s3Client.getObjectAsBytes(any(GetObjectRequest.class)))
          .thenThrow(NoSuchKeyException.builder().message("nope").build());

      assertThatThrownBy(() -> service.loadPhotoBytes("/photos/abc.jpg"))
          .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("other S3 errors map to a 500 PlantPalException")
    void otherError() {
      when(byteRedisTemplate.opsForValue()).thenReturn(byteValueOps);
      when(s3Client.getObjectAsBytes(any(GetObjectRequest.class)))
          .thenThrow(AwsServiceException.builder().message("boom").build());

      assertThatThrownBy(() -> service.loadPhotoBytes("/photos/abc.jpg"))
          .isInstanceOf(PlantPalException.class);
    }
  }

  @Test
  @DisplayName("overwritePhoto() replaces the object under the same key and refreshes the cache")
  void overwrite() {
    when(byteRedisTemplate.opsForValue()).thenReturn(byteValueOps);

    service.overwritePhoto("/photos/abc.jpg", new byte[] {4});

    ArgumentCaptor<PutObjectRequest> req = ArgumentCaptor.forClass(PutObjectRequest.class);
    verify(s3Client).putObject(req.capture(), any(RequestBody.class));
    assertThat(req.getValue().key()).isEqualTo("plantpal/abc.jpg");
    verify(byteValueOps).set("photo:abc", new byte[] {4}, Duration.ofDays(30));
  }

  @Nested
  @DisplayName("deletePhoto()")
  class DeletePhoto {

    @Test
    @DisplayName("removes the object and evicts the cache")
    void deletes() {
      service.deletePhoto("/photos/abc.jpg");

      ArgumentCaptor<DeleteObjectRequest> req = ArgumentCaptor.forClass(DeleteObjectRequest.class);
      verify(s3Client).deleteObject(req.capture());
      assertThat(req.getValue().bucket()).isEqualTo(BUCKET);
      assertThat(req.getValue().key()).isEqualTo("plantpal/abc.jpg");
      verify(byteRedisTemplate).delete("photo:abc");
    }

    @Test
    @DisplayName("ignores null and non-/photos/ URLs")
    void ignores() {
      service.deletePhoto(null);
      service.deletePhoto("https://elsewhere/x.jpg");

      verify(s3Client, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    @DisplayName("S3 failure is logged, not thrown")
    void failureSwallowed() {
      when(s3Client.deleteObject(any(DeleteObjectRequest.class)))
          .thenThrow(AwsServiceException.builder().message("boom").build());

      service.deletePhoto("/photos/abc.jpg");

      verify(byteRedisTemplate, never()).delete(any(String.class));
    }
  }
}
