package com.plantpal.shared.storage.migration;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Copies photos from a {@link PhotoSource} to a {@link PhotoTarget}. Idempotent: objects already in
 * the target are skipped, nothing is ever overwritten or deleted. In a dry run nothing is read from
 * the source and nothing is written.
 */
public class PhotoMigrationService {

  private static final Logger log = LoggerFactory.getLogger(PhotoMigrationService.class);

  private final PhotoSource source;
  private final PhotoTarget target;

  public PhotoMigrationService(PhotoSource source, PhotoTarget target) {
    this.source = source;
    this.target = target;
  }

  /**
   * @param found distinct photo URLs examined
   * @param copied photos copied (in a dry run: photos that would be copied)
   * @param skipped photos already present in the target
   * @param failed photos that could not be read or written
   */
  public record Summary(int found, int copied, int skipped, int failed) {}

  public Summary migrate(Collection<String> photoUrls, boolean dryRun) {
    Set<String> urls = new LinkedHashSet<>(photoUrls);
    int copied = 0;
    int skipped = 0;
    int failed = 0;
    for (String url : urls) {
      try {
        String key = target.keyFor(url);
        if (target.exists(key)) {
          skipped++;
        } else if (dryRun) {
          copied++;
        } else {
          target.put(key, source.load(url));
          copied++;
        }
      } catch (RuntimeException e) {
        failed++;
        log.warn("Photo migration failed for {}: {}", url, e.getMessage());
      }
    }
    return new Summary(urls.size(), copied, skipped, failed);
  }
}
