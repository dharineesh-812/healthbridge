package com.healthbridge.document;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

@Component
class ClamDocumentSecurityScanner implements DocumentSecurityScanner {
  private final String host;
  private final int port;
  private final boolean developmentBypass;

  ClamDocumentSecurityScanner(Environment environment,@Value("${HEALTHBRIDGE_CLAMD_HOST:}") String host,
      @Value("${HEALTHBRIDGE_CLAMD_PORT:3310}") int port,
      @Value("${HEALTHBRIDGE_MEDICAL_DEV_ALLOW_UNSCANNED:false}") boolean bypass) {
    this.host = host;
    this.port = port;
    developmentBypass = bypass && environment.acceptsProfiles(Profiles.of("dev"));
  }

  @Override
  public Result scan(Path file) {
    if (host.isBlank()) return developmentBypass ? Result.DEVELOPMENT_BYPASS : Result.UNAVAILABLE;
    try (var socket = new Socket()) {
      var deadline = CompletableFuture.runAsync(() -> close(socket),CompletableFuture.delayedExecutor(20,TimeUnit.SECONDS));
      try {
        socket.connect(new InetSocketAddress(host,port),3000);
        socket.setSoTimeout(10000);
        var output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        output.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
        try (var source = Files.newInputStream(file)) {
          var buffer = new byte[8192];
          for (int count; (count=source.read(buffer))!=-1;) {
            output.writeInt(count);
            output.write(buffer,0,count);
          }
        }
        output.writeInt(0);
        output.flush();
        var response = new ByteArrayOutputStream();
        var input = socket.getInputStream();
        for (int value; response.size()<512 && (value=input.read())>0;) response.write(value);
        var verdict = response.toString(StandardCharsets.US_ASCII);
        if (verdict.equals("stream: OK")) return Result.PASSED;
        if (verdict.startsWith("stream: ") && verdict.endsWith(" FOUND")) return Result.REJECTED;
        return Result.UNAVAILABLE;
      } finally {
        deadline.cancel(false);
      }
    } catch (IOException e) {
      return Result.UNAVAILABLE;
    }
  }

  private static void close(Socket socket) {
    try { socket.close(); } catch (IOException ignored) { }
  }
}
