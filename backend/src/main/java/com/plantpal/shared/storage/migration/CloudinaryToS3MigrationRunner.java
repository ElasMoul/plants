package com.plantpal.shared.storage.migration;

import com.cloudinary.Cloudinary;
import com.plantpal.shared.storage.S3FileStorageService;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * One-off command copying every photo referenced by {@code identifications.photo_url} and {@code
 * plants.photo_url} from Cloudinary to the EU S3 bucket (PLA-136).
 *
 * <p>Usage: start the backend with {@code app.storage.migrate-cloudinary-to-s3=true} (env {@code
 * APP_STORAGE_MIGRATE_CLOUDINARY_TO_S3=true}), {@code CLOUDINARY_URL} and the {@code S3_*}
 * settings. Without {@code --apply} it is a DRY RUN: it reports what would be copied and changes
 * nothing. With {@code --apply} it copies; objects already in the bucket are skipped, so re-running
 * is safe. Nothing is deleted or overwritten and DB URLs are untouched. The process exits with code
 * 1 when any photo failed, 0 otherwise. Works whatever {@code app.storage.type} is active; run it
 * with {@code --spring.main.web-application-type=none} to keep the web server out of it.
 */
@Component
@ConditionalOnProperty(name = "app.storage.migrate-cloudinary-to-s3", havingValue = "true")
public class CloudinaryToS3MigrationRunner implements ApplicationRunner {

  private static final Logger log = LoggerFactory.getLogger(CloudinaryToS3MigrationRunner.class);

  private static final String PHOTO_URLS_SQL =
      "SELECT photo_url FROM identifications WHERE photo_url LIKE '/photos/%' "
          + "UNION SELECT photo_url FROM plants WHERE photo_url LIKE '/photos/%'";

  private final JdbcTemplate jdbcTemplate;
  private final ApplicationContext context;
  private final String cloudinaryUrl;
  private final String endpoint;
  private final String region;
  private final String bucket;
  private final String accessKey;
  private final String secretKey;

  public CloudinaryToS3MigrationRunner(
      JdbcTemplate jdbcTemplate,
      ApplicationContext context,
      @Value("${app.storage.cloudinary-url:${CLOUDINARY_URL:}}") String cloudinaryUrl,
      @Value("${app.storage.s3.endpoint:}") String endpoint,
      @Value("${app.storage.s3.region:}") String region,
      @Value("${app.storage.s3.bucket:}") String bucket,
      @Value("${app.storage.s3.access-key:}") String accessKey,
      @Value("${app.storage.s3.secret-key:}") String secretKey) {
    this.jdbcTemplate = jdbcTemplate;
    this.context = context;
    this.cloudinaryUrl = cloudinaryUrl;
    this.endpoint = endpoint;
    this.region = region;
    this.bucket = bucket;
    this.accessKey = accessKey;
    this.secretKey = secretKey;
  }

  @Override
  public void run(ApplicationArguments args) {
    requireSettings();
    boolean apply = args.containsOption("apply") || args.getNonOptionArgs().contains("--apply");
    log.info("Cloudinary -> S3 photo migration: {}", apply ? "APPLY" : "DRY RUN");

    List<String> urls = jdbcTemplate.queryForList(PHOTO_URLS_SQL, String.class);
    S3Client s3 = buildS3Client();
    PhotoMigrationService.Summary summary =
        new PhotoMigrationService(buildSource(), new S3PhotoTarget(s3, bucket))
            .migrate(urls, !apply);
    log.info(
        "Cloudinary -> S3 photo migration finished [{}]: found={} copied={} skipped={} failed={}",
        apply ? "APPLY" : "DRY RUN",
        summary.found(),
        summary.copied(),
        summary.skipped(),
        summary.failed());

    if (summary.failed() > 0) {
      // A failing runner makes SpringApplication.run fail: the context closes and the JVM exits
      // non-zero.
      throw new IllegalStateException(summary.failed() + " photo(s) failed to migrate");
    }
    SpringApplication.exit(context, () -> 0);
  }

  private PhotoSource buildSource() {
    Cloudinary cloudinary = new Cloudinary(cloudinaryUrl);
    RestClient client =
        RestClient.builder()
            .baseUrl("https://res.cloudinary.com/" + cloudinary.config.cloudName + "/image/upload/")
            .build();
    return photoUrl -> {
      String filename = photoUrl.substring(photoUrl.lastIndexOf('/') + 1);
      byte[] bytes = client.get().uri("plantpal/" + filename).retrieve().body(byte[].class);
      if (bytes == null || bytes.length == 0) {
        throw new IllegalStateException("Empty or missing Cloudinary object: " + filename);
      }
      return bytes;
    };
  }

  private S3Client buildS3Client() {
    return S3Client.builder()
        .endpointOverride(URI.create(endpoint))
        .region(Region.of(region))
        .credentialsProvider(
            StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
        .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
        .build();
  }

  private void requireSettings() {
    List<String> missing = new ArrayList<>();
    check(missing, cloudinaryUrl, "CLOUDINARY_URL");
    check(missing, endpoint, "S3_ENDPOINT");
    check(missing, region, "S3_REGION");
    check(missing, bucket, "S3_BUCKET");
    check(missing, accessKey, "S3_ACCESS_KEY");
    check(missing, secretKey, "S3_SECRET_KEY");
    if (!missing.isEmpty()) {
      throw new IllegalStateException(
          "Photo migration needs these settings: " + String.join(", ", missing));
    }
  }

  private static void check(List<String> missing, String value, String name) {
    if (value == null || value.isBlank()) {
      missing.add(name);
    }
  }

  /** S3 target using the same key derivation as {@link S3FileStorageService}. */
  static final class S3PhotoTarget implements PhotoTarget {

    private final S3Client s3;
    private final String bucket;

    S3PhotoTarget(S3Client s3, String bucket) {
      this.s3 = s3;
      this.bucket = bucket;
    }

    @Override
    public String keyFor(String photoUrl) {
      return S3FileStorageService.keyForUrl(photoUrl);
    }

    @Override
    public boolean exists(String key) {
      try {
        s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
        return true;
      } catch (NoSuchKeyException e) {
        log.debug("Object {} not in bucket yet", key, e);
        return false;
      }
    }

    @Override
    public void put(String key, byte[] bytes) {
      s3.putObject(
          PutObjectRequest.builder()
              .bucket(bucket)
              .key(key)
              .contentType(S3FileStorageService.contentTypeForFilename(key))
              .build(),
          RequestBody.fromBytes(bytes));
    }
  }
}
