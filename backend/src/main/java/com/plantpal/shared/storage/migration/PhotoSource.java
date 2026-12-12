package com.plantpal.shared.storage.migration;

/** Where existing photos are read from (Cloudinary in production). */
public interface PhotoSource {

  /** Returns the photo bytes; throws if the photo is missing or empty. */
  byte[] load(String photoUrl);
}
