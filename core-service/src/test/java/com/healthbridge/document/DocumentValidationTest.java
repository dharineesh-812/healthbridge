package com.healthbridge.document;

import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionJavaScript;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.util.unit.DataSize;
import org.springframework.web.server.ResponseStatusException;

class DocumentValidationTest {
  @TempDir Path scratch;
  private final DocumentValidation validation = new DocumentValidation(DataSize.ofKilobytes(20));

  @Test void acceptsAnActualPdfAndCalculatesChecksumWithoutTrustingTheFilename() throws Exception {
    byte[] file = pdf(false);
    Path target = scratch.resolve("sample");
    var type = validation.metadata("Synthetic lab report.pdf","application/pdf",file.length);
    var result = validation.copyAndValidate(new ByteArrayInputStream(file),target,type);
    try (var saved = Files.newInputStream(target)) { assertEquals(result,validation.checksum(saved)); }
    assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file)),result.checksum());
  }

  @Test void rejectsUnsafeNamesMismatchedTypesEmptyOversizedAndExecutableFiles() throws Exception {
    assertStatus(400,() -> validation.metadata("../lab.pdf","application/pdf",10));
    assertStatus(400,() -> validation.metadata("lab.pdf","application/pdf",0));
    assertStatus(415,() -> validation.metadata("image.png","image/jpeg",10));
    assertStatus(415,() -> validation.metadata("graphic.svg","image/svg+xml",10));
    assertStatus(413,() -> validation.metadata("lab.pdf","application/pdf",21*1024));
    var type = validation.metadata("a.pdf","application/pdf",4);
    assertStatus(415,() -> validation.copyAndValidate(new ByteArrayInputStream(new byte[] {77,90,0,0}),scratch.resolve("fake"),type));
    assertStatus(413,() -> validation.copyAndValidate(new ByteArrayInputStream(new byte[21*1024]),scratch.resolve("large"),type));
  }

  @Test void verifiesPngAndJpegContent() throws Exception {
    var image = new java.awt.image.BufferedImage(2,2,java.awt.image.BufferedImage.TYPE_INT_RGB);
    for (var format : java.util.List.of("png","jpeg")) {
      var bytes = new ByteArrayOutputStream();
      assertTrue(javax.imageio.ImageIO.write(image,format,bytes));
      var content = bytes.toByteArray();
      var type = validation.metadata("synthetic."+format,"image/"+format,content.length);
      assertEquals(content.length,validation.copyAndValidate(new ByteArrayInputStream(content),scratch.resolve(format),type).size());
    }
  }

  @Test void refusesActivePdfContentAndDisablesScanningBypassOutsideDevelopment() throws Exception {
    var file = pdf(true);
    var type = validation.metadata("active.pdf","application/pdf",file.length);
    assertStatus(415,() -> validation.copyAndValidate(new ByteArrayInputStream(file),scratch.resolve("active"),type));
    var env = new MockEnvironment();
    assertEquals(DocumentSecurityScanner.Result.UNAVAILABLE,new ClamDocumentSecurityScanner(env,"",3310,true).scan(scratch));
    env.setActiveProfiles("dev");
    assertEquals(DocumentSecurityScanner.Result.DEVELOPMENT_BYPASS,new ClamDocumentSecurityScanner(env,"",3310,true).scan(scratch));
  }

  public static byte[] pdf(boolean active) throws IOException {
    try (var pdf = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
      pdf.addPage(new PDPage());
      if (active) pdf.getDocumentCatalog().setOpenAction(new PDActionJavaScript("void 0"));
      pdf.save(bytes);
      return bytes.toByteArray();
    }
  }

  private static void assertStatus(int status,org.junit.jupiter.api.function.Executable operation) {
    assertEquals(status,assertThrows(ResponseStatusException.class,operation).getStatusCode().value());
  }
}
