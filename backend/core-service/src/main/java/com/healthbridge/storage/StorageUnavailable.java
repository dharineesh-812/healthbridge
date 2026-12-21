package com.healthbridge.storage;

public class StorageUnavailable extends RuntimeException {
  public StorageUnavailable() { super("Medical document storage is temporarily unavailable."); }
}
