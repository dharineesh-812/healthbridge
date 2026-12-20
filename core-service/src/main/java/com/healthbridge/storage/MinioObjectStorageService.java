package com.healthbridge.storage;

import io.minio.*;
import io.minio.errors.ErrorResponseException;
import java.io.InputStream;
import java.util.Iterator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class MinioObjectStorageService implements ObjectStorageService {
  private final MinioClient client;
  private final String bucket;

  public MinioObjectStorageService(@Value("${MINIO_ENDPOINT:}") String endpoint,
      @Value("${MINIO_ACCESS_KEY:}") String accessKey,@Value("${MINIO_SECRET_KEY:}") String secretKey,
      @Value("${MINIO_MEDICAL_RECORDS_BUCKET:medical-records}") String bucket) {
    this.bucket = bucket;
    if (endpoint.isBlank() || accessKey.isBlank() || secretKey.isBlank()) {
      client = null;
    } else {
      client = MinioClient.builder().endpoint(endpoint).credentials(accessKey,secretKey).build();
      client.setTimeout(3000,30000,30000);
    }
  }

  @Override
  public void uploadObject(String key,InputStream stream,long size,String type) {
    call(() -> client.putObject(PutObjectArgs.builder().bucket(bucket).object(key)
        .stream(stream,size,-1L).contentType(type).build()));
  }

  @Override
  public InputStream downloadObject(String key) {
    return call(() -> client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build()));
  }

  @Override
  public void deleteObject(String key) {
    call(() -> {
      client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
      return null;
    });
  }

  @Override
  public boolean objectExists(String key) { return getObjectMetadata(key)!=null; }

  @Override
  public Metadata getObjectMetadata(String key) {
    return call(() -> {
      try {
        var info = client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build());
        return new Metadata(key,info.size(),info.lastModified().toInstant());
      } catch (ErrorResponseException e) {
        if ("NoSuchKey".equals(e.errorResponse().code()) || "NoSuchObject".equals(e.errorResponse().code())) return null;
        throw e;
      }
    });
  }

  @Override
  public Iterable<Metadata> listObjects(String after) {
    var request = ListObjectsArgs.builder().bucket(bucket).prefix("medical/").recursive(true).maxKeys(100);
    if (after!=null) request.startAfter(after);
    var objects = call(() -> client.listObjects(request.build()));
    return () -> new Iterator<>() {
      private final Iterator<Result<io.minio.messages.Item>> cursor = objects.iterator();
      @Override public boolean hasNext() { return call(cursor::hasNext); }
      @Override public Metadata next() {
        return call(() -> {
          var object = cursor.next().get();
          return new Metadata(object.objectName(),object.size(),object.lastModified().toInstant());
        });
      }
    };
  }

  @Override
  public boolean healthy() {
    try { return call(() -> client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())); }
    catch (StorageUnavailable e) { return false; }
  }

  private interface StorageCall<T> { T run() throws Exception; }

  private <T> T call(StorageCall<T> operation) {
    if (client==null) throw new StorageUnavailable();
    try { return operation.run(); }
    catch (Exception e) { throw new StorageUnavailable(); }
  }
}
