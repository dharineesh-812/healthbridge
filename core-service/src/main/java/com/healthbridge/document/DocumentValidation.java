package com.healthbridge.document;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.server.ResponseStatusException;

@Component
public class DocumentValidation {
  public record FileType(String filename,String extension,String mime) {}
  public record Content(long size,String checksum) {}

  private static final byte[] PNG = {(byte)137,80,78,71,13,10,26,10};
  private static final Set<String> PDF_UNSAFE_KEYS = Set.of("JavaScript","JS","OpenAction","AA","EmbeddedFiles",
      "EF","Launch","RichMedia","XFA");
  private static final Set<String> PDF_UNSAFE_ACTIONS = Set.of("JavaScript","Launch","SubmitForm","ImportData","GoToR","GoToE");
  private final long maximum;

  public DocumentValidation(@Value("${HEALTHBRIDGE_MEDICAL_MAX_FILE_SIZE:20MB}") DataSize limit) {
    maximum = limit.toBytes();
    if (maximum<1) throw new IllegalArgumentException("Invalid medical document size limit");
  }

  public long maximum() { return maximum; }

  public FileType metadata(String filename,String declaredType,long size) {
    if (size<=0) throw invalid(HttpStatus.BAD_REQUEST,"Choose a non-empty file.");
    if (size>maximum) throw oversized();
    if (filename==null || filename.length()>160 || !filename.matches("[\\p{L}\\p{N}][\\p{L}\\p{N} _().-]*")
        || filename.contains("..")) throw invalid(HttpStatus.BAD_REQUEST,"Use a simple filename without path separators or control characters.");
    var extension = filename.substring(filename.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
    var mime = switch (extension) {
      case "pdf" -> "application/pdf";
      case "jpg","jpeg" -> "image/jpeg";
      case "png" -> "image/png";
      default -> throw invalid(HttpStatus.UNSUPPORTED_MEDIA_TYPE,"Only PDF, JPEG and PNG documents are supported.");
    };
    if (declaredType!=null && !"application/octet-stream".equalsIgnoreCase(declaredType) && !mime.equalsIgnoreCase(declaredType))
      throw invalid(HttpStatus.UNSUPPORTED_MEDIA_TYPE,"The filename and declared file type disagree.");
    return new FileType(filename,extension,mime);
  }

  public Content copyAndValidate(InputStream input,Path target,FileType type) throws IOException {
    var digest = sha256();
    long total = 0;
    try (var output = Files.newOutputStream(target)) {
      var buffer = new byte[16*1024];
      for (int count; (count=input.read(buffer))!=-1;) {
        total += count;
        if (total>maximum) throw oversized();
        digest.update(buffer,0,count);
        output.write(buffer,0,count);
      }
    }
    if (total==0) throw invalid(HttpStatus.BAD_REQUEST,"Choose a non-empty file.");
    validateContent(target,type);
    return new Content(total,HexFormat.of().formatHex(digest.digest()));
  }

  public Content checksum(InputStream input) throws IOException {
    long total = 0;
    var digest = sha256();
    var buffer = new byte[16*1024];
    for (int count; (count=input.read(buffer))!=-1;) {
      total += count;
      if (total>maximum) throw new IOException("Stored file exceeds the transfer limit.");
      digest.update(buffer,0,count);
    }
    return new Content(total,HexFormat.of().formatHex(digest.digest()));
  }

  private void validateContent(Path file,FileType type) {
    try (var input = Files.newInputStream(file)) {
      byte[] magic = input.readNBytes(8);
      switch (type.mime()) {
        case "application/pdf" -> {
          if (!new String(magic,StandardCharsets.US_ASCII).startsWith("%PDF-")) throw unsupported();
          validatePdf(file);
        }
        case "image/png" -> {
          if (!Arrays.equals(magic,PNG)) throw unsupported();
          validateImage(file,"png");
        }
        case "image/jpeg" -> {
          if (magic.length<3 || magic[0]!=(byte)0xff || magic[1]!=(byte)0xd8 || magic[2]!=(byte)0xff)
            throw unsupported();
          validateImage(file,"JPEG");
        }
        default -> throw unsupported();
      }
    } catch (IOException | IllegalArgumentException e) {
      throw unsupported();
    }
  }

  private static void validateImage(Path file,String format) throws IOException {
    try (var image = ImageIO.createImageInputStream(file.toFile())) {
      var readers = ImageIO.getImageReaders(image);
      if (!readers.hasNext()) throw unsupported();
      var reader = readers.next();
      try {
        if (!format.equalsIgnoreCase(reader.getFormatName())) throw unsupported();
        reader.setInput(image,true,true);
        long pixels = (long)reader.getWidth(0)*reader.getHeight(0);
        if (pixels<1 || pixels>16_000_000 || reader.read(0)==null) throw unsupported();
      } finally { reader.dispose(); }
    }
  }

  private static void validatePdf(Path file) throws IOException {
    try (var tail = new RandomAccessFile(file.toFile(),"r")) {
      tail.seek(Math.max(0,tail.length()-1024));
      var end = new byte[(int)(tail.length()-tail.getFilePointer())];
      tail.readFully(end);
      if (!new String(end,StandardCharsets.ISO_8859_1).stripTrailing().endsWith("%%EOF")) throw unsupported();
    }
    try (var pdf = Loader.loadPDF(file.toFile(),org.apache.pdfbox.io.IOUtils.createTempFileOnlyStreamCache())) {
      if (pdf.isEncrypted() || pdf.getNumberOfPages()<1 || pdf.getNumberOfPages()>500) throw unsupported();
      for (var key : pdf.getDocument().getXrefTable().keySet()) {
        var object = pdf.getDocument().getObjectFromPool(key).getObject();
        if (object instanceof COSDictionary dictionary) rejectActivePdf(dictionary,0);
      }
    }
  }

  private static void rejectActivePdf(COSBase object,int depth) {
    if (depth>20) throw unsupported();
    if (object instanceof COSDictionary dictionary) {
      if (dictionary.keySet().stream().map(COSName::getName).anyMatch(PDF_UNSAFE_KEYS::contains)
          || PDF_UNSAFE_ACTIONS.contains(Objects.toString(dictionary.getNameAsString(COSName.S),"")))
        throw unsupported();
      for (var value : dictionary.getValues()) rejectActivePdf(value,depth+1);
    } else if (object instanceof COSArray array) {
      for (var entry : array) rejectActivePdf(entry,depth+1);
    }
  }

  private ResponseStatusException oversized() { return invalid(HttpStatus.PAYLOAD_TOO_LARGE,"The file exceeds the upload size limit."); }

  private static ResponseStatusException unsupported() {
    return invalid(HttpStatus.UNSUPPORTED_MEDIA_TYPE,"The document is invalid, active, or does not match its declared type.");
  }

  private static ResponseStatusException invalid(HttpStatus status,String message) { return new ResponseStatusException(status,message); }

  private static MessageDigest sha256() {
    try { return MessageDigest.getInstance("SHA-256"); }
    catch (NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 unavailable"); }
  }
}
