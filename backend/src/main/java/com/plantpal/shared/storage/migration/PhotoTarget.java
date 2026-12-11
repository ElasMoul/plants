package com.plantpal.shared.storage.migration;

/** Where photos are copied to (the EU S3 bucket in production). */
public interface PhotoTarget {

  /** Bucket key for a {@code /photos/{filename}} URL. */
  String keyFor(String photoUrl);

  boolean exists(String key);

  void put(String key, byte[] bytes);
}
