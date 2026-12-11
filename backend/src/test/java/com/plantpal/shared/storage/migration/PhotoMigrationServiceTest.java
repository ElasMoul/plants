package com.plantpal.shared.storage.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.plantpal.shared.storage.S3FileStorageService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("PhotoMigrationService - Unit Tests")
class PhotoMigrationServiceTest {

  static class FakeSource implements PhotoSource {
    final Map<String, byte[]> photos = new HashMap<>();
    final List<String> reads = new ArrayList<>();

    @Override
    public byte[] load(String photoUrl) {
      reads.add(photoUrl);
      byte[] b = photos.get(photoUrl);
      if (b == null) {
        throw new IllegalStateException("missing " + photoUrl);
      }
      return b;
    }
  }

  static class FakeTarget implements PhotoTarget {
    final Map<String, byte[]> objects = new HashMap<>();
    int puts;

    @Override
    public String keyFor(String photoUrl) {
      return S3FileStorageService.keyForUrl(photoUrl);
    }

    @Override
    public boolean exists(String key) {
      return objects.containsKey(key);
    }

    @Override
    public void put(String key, byte[] bytes) {
      puts++;
      objects.put(key, bytes);
    }
  }

  private final FakeSource source = new FakeSource();
  private final FakeTarget target = new FakeTarget();
  private final PhotoMigrationService service = new PhotoMigrationService(source, target);

  private void givenPhotos(String... urls) {
    for (String u : urls) {
      source.photos.put(u, u.getBytes());
    }
  }

  @Test
  @DisplayName("dry run writes and reads nothing, reports would-copy count")
  void dryRun() {
    givenPhotos("/photos/a.jpg", "/photos/b.png");
    target.objects.put("plantpal/b.png", new byte[] {1});

    var summary = service.migrate(List.of("/photos/a.jpg", "/photos/b.png"), true);

    assertThat(summary).isEqualTo(new PhotoMigrationService.Summary(2, 1, 1, 0));
    assertThat(target.puts).isZero();
    assertThat(source.reads).isEmpty();
  }

  @Test
  @DisplayName("apply copies every photo with identical bytes under plantpal/{filename}")
  void apply() {
    givenPhotos("/photos/a.jpg", "/photos/b.png");

    var summary = service.migrate(List.of("/photos/a.jpg", "/photos/b.png"), false);

    assertThat(summary).isEqualTo(new PhotoMigrationService.Summary(2, 2, 0, 0));
    assertThat(target.objects).containsEntry("plantpal/a.jpg", "/photos/a.jpg".getBytes());
    assertThat(target.objects).containsEntry("plantpal/b.png", "/photos/b.png".getBytes());
  }

  @Test
  @DisplayName("second run copies nothing and skips everything")
  void idempotent() {
    givenPhotos("/photos/a.jpg", "/photos/b.png");
    List<String> urls = List.of("/photos/a.jpg", "/photos/b.png");
    service.migrate(urls, false);
    int putsAfterFirst = target.puts;

    var summary = service.migrate(urls, false);

    assertThat(summary).isEqualTo(new PhotoMigrationService.Summary(2, 0, 2, 0));
    assertThat(target.puts).isEqualTo(putsAfterFirst);
  }

  @Test
  @DisplayName("a failing read counts as failed and the others still copy")
  void failureIsIsolated() {
    givenPhotos("/photos/a.jpg", "/photos/c.jpg");

    var summary =
        service.migrate(List.of("/photos/a.jpg", "/photos/gone.jpg", "/photos/c.jpg"), false);

    assertThat(summary).isEqualTo(new PhotoMigrationService.Summary(3, 2, 0, 1));
    assertThat(target.objects).containsOnlyKeys("plantpal/a.jpg", "plantpal/c.jpg");
  }

  @Test
  @DisplayName("duplicate URLs are copied once")
  void duplicates() {
    givenPhotos("/photos/a.jpg");

    var summary = service.migrate(List.of("/photos/a.jpg", "/photos/a.jpg"), false);

    assertThat(summary).isEqualTo(new PhotoMigrationService.Summary(1, 1, 0, 0));
    assertThat(target.puts).isEqualTo(1);
  }

  @Test
  @DisplayName("target key for /photos/abc.jpg is plantpal/abc.jpg")
  void key() {
    assertThat(S3FileStorageService.keyForUrl("/photos/abc.jpg")).isEqualTo("plantpal/abc.jpg");
  }
}
