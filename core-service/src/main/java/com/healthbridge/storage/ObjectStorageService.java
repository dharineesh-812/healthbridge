package com.healthbridge.storage;

import java.io.InputStream;
import java.time.Instant;

public interface ObjectStorageService {
  record Metadata(String key,long size,Instant modifiedAt) {}

  void uploadObject(String key,InputStream bytes,long size,String type);
  InputStream downloadObject(String key);
  void deleteObject(String key);
  boolean objectExists(String key);
  Metadata getObjectMetadata(String key);
  Iterable<Metadata> listObjects(String after);
  boolean healthy();
}
