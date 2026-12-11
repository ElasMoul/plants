package com.plantpal.shared.storage;

import com.plantpal.shared.exception.PlantPalException;
import com.plantpal.shared.exception.ResourceNotFoundException;
import java.io.IOException;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;
import org.apache.commons.codec.digest.DigestUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * Photo store backed by an S3-compatible bucket in an EU region ({@code app.storage.type=s3}, e.g.
 * OVH Object Storage). The bucket stays private: bytes reach the browser only through the backend's
 * {@code /photos/{uuid}.{ext}} URL, which is identical to the other implementations, and the same
 * Redis byte-cache and SHA-256 dedup keys are used.
 *
 * <p>Not annotated {@code @Service}; the bean is assembled (and validated fail-fast) by {@link
 * com.plantpal.shared.config.StorageConfig}, like the Cloudinary store.
 */
public class S3FileStorageService implements FileStorageService {

  private static final Logger log = LoggerFactory.getLogger(S3FileStorageService.class);

  private static final Duration PHOTO_TTL = Duration.ofDays(30);
  private static final String PHOTO_KEY_PREFIX = "photo:";
  private static final String PHOTO_HASH_KEY_PREFIX = "photo:hash:";
  private static final String PHOTOS_FOLDER = "plantpal";
  private static final String PHOTOS_URL_PREFIX = "/photos/";

  private final S3Client s3Client;
  private final String bucket;
  private final RedisTemplate<String, byte[]> byteRedisTemplate;
  private final StringRedisTemplate stringRedisTemplate;

  public S3FileStorageService(
      S3Client s3Client,
      String bucket,
      RedisTemplate<String, byte[]> byteRedisTemplate,
      StringRedisTemplate stringRedisTemplate) {
    this.s3Client = s3Client;
    this.bucket = bucket;
    this.byteRedisTemplate = byteRedisTemplate;
    this.stringRedisTemplate = stringRedisTemplate;
  }

  @Override
  public String savePhoto(MultipartFile file) {
    try {
      byte[] fileBytes = file.getBytes();
      String hash = DigestUtils.sha256Hex(fileBytes);

      String existingUrl = stringRedisTemplate.opsForValue().get(PHOTO_HASH_KEY_PREFIX + hash);
      if (existingUrl != null) {
        log.info("Photo dedup hit [hash={}]", hash);
        return existingUrl;
      }

      String uuid = UUID.randomUUID().toString();
      String ext = extensionOf(file.getOriginalFilename());
      put(uuid + "." + ext, fileBytes);

      String url = PHOTOS_URL_PREFIX + uuid + "." + ext;
      byteRedisTemplate.opsForValue().set(PHOTO_KEY_PREFIX + uuid, fileBytes, PHOTO_TTL);
      stringRedisTemplate.opsForValue().set(PHOTO_HASH_KEY_PREFIX + hash, url, PHOTO_TTL);
      return url;
    } catch (IOException | SdkException e) {
      log.error("Failed to save photo to S3", e);
      throw new PlantPalException("Failed to save photo", 500);
    }
  }

  @Override
  public byte[] loadPhotoBytes(String photoUrl) {
    String filename = photoUrl.substring(photoUrl.lastIndexOf('/') + 1);
    String uuid = uuidOf(filename);

    byte[] cached = byteRedisTemplate.opsForValue().get(PHOTO_KEY_PREFIX + uuid);
    if (cached != null) {
      return cached;
    }

    try {
      byte[] bytes =
          s3Client
              .getObjectAsBytes(
                  GetObjectRequest.builder().bucket(bucket).key(key(filename)).build())
              .asByteArray();
      byteRedisTemplate.opsForValue().set(PHOTO_KEY_PREFIX + uuid, bytes, PHOTO_TTL);
      return bytes;
    } catch (NoSuchKeyException e) {
      log.debug("Photo not found in S3: {}", filename, e);
      throw new ResourceNotFoundException("Photo not found: " + photoUrl);
    } catch (SdkException e) {
      log.error("Failed to load photo from S3: {}", filename, e);
      throw new PlantPalException("Failed to load photo", 500);
    }
  }

  @Override
  public void overwritePhoto(String photoUrl, byte[] bytes) {
    String filename = photoUrl.substring(photoUrl.lastIndexOf('/') + 1);
    try {
      put(filename, bytes);
      byteRedisTemplate.opsForValue().set(PHOTO_KEY_PREFIX + uuidOf(filename), bytes, PHOTO_TTL);
    } catch (SdkException e) {
      log.error("Failed to overwrite photo in S3: {}", filename, e);
      throw new PlantPalException("Failed to overwrite photo", 500);
    }
  }

  @Override
  public void deletePhoto(String url) {
    if (url == null || !url.startsWith(PHOTOS_URL_PREFIX)) {
      return;
    }
    String filename = url.substring(PHOTOS_URL_PREFIX.length());
    try {
      s3Client.deleteObject(
          DeleteObjectRequest.builder().bucket(bucket).key(key(filename)).build());
      byteRedisTemplate.delete(PHOTO_KEY_PREFIX + uuidOf(filename));
      log.debug("Deleted photo from S3: {}", filename);
    } catch (SdkException e) {
      log.warn("Failed to delete photo from S3: {}", filename, e);
    }
  }

  private void put(String filename, byte[] bytes) {
    // No ACL: the bucket stays private.
    s3Client.putObject(
        PutObjectRequest.builder()
            .bucket(bucket)
            .key(key(filename))
            .contentType(contentTypeOf(filename))
            .build(),
        RequestBody.fromBytes(bytes));
  }

  /**
   * Bucket key for a stored photo URL: {@code /photos/abc.jpg} maps to {@code plantpal/abc.jpg}.
   */
  public static String keyForUrl(String photoUrl) {
    return key(photoUrl.substring(photoUrl.lastIndexOf('/') + 1));
  }

  /** Content type used when storing a photo whose key or filename ends in this extension. */
  public static String contentTypeForFilename(String filename) {
    return contentTypeOf(filename);
  }

  private static String key(String filename) {
    return PHOTOS_FOLDER + "/" + filename;
  }

  private static String uuidOf(String filename) {
    return filename.contains(".") ? filename.substring(0, filename.lastIndexOf('.')) : filename;
  }

  private static String extensionOf(String originalFilename) {
    if (originalFilename != null && originalFilename.contains(".")) {
      String ext =
          originalFilename
              .substring(originalFilename.lastIndexOf('.') + 1)
              .toLowerCase(Locale.ROOT);
      if (ext.matches("[a-z0-9]{1,5}")) {
        return ext;
      }
    }
    return "jpg";
  }

  private static String contentTypeOf(String filename) {
    String ext = filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    return switch (ext) {
      case "png" -> "image/png";
      case "webp" -> "image/webp";
      case "gif" -> "image/gif";
      case "heic" -> "image/heic";
      default -> "image/jpeg";
    };
  }
}
