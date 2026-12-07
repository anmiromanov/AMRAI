package com.amrai;

import com.intellij.openapi.vfs.VirtualFile;
import com.amrai.util.EditorUtil;
import com.amrai.util.file.FileUtil;
import java.io.File;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record ReferencedFile(String fileName, String filePath, String fileContent,
                             boolean directory) {

  public ReferencedFile(String fileName, String filePath, String fileContent) {
    this(fileName, filePath, fileContent, false);
  }

  public static ReferencedFile from(File file) {
    return new ReferencedFile(
        file.getName(),
        file.getPath(),
        FileUtil.readContent(file),
        file.isDirectory()
    );
  }

  public static ReferencedFile from(VirtualFile virtualFile) {
    try {
      boolean directory = virtualFile.isDirectory();
      return new ReferencedFile(
          virtualFile.getName(),
          virtualFile.getPath(),
          directory ? "" : getVirtualFileContent(virtualFile),
          directory
      );
    } catch (Exception e) {
      return new ReferencedFile(
          virtualFile.getName(),
          virtualFile.getPath(),
          "",
          false
      );
    }
  }

  private static String getVirtualFileContent(VirtualFile virtualFile) {
    if (virtualFile.isDirectory()) {
      return "";
    }
    return EditorUtil.getFileContent(virtualFile);
  }

  public String getFileExtension() {
    Pattern pattern = Pattern.compile("[^.]+$");
    Matcher matcher = pattern.matcher(fileName);

    if (matcher.find()) {
      return matcher.group();
    }
    return "";
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (o == null || getClass() != o.getClass()) {
      return false;
    }

    ReferencedFile that = (ReferencedFile) o;
    return Objects.equals(filePath, that.filePath);
  }

  @Override
  public int hashCode() {
    return Objects.hash(filePath);
  }
}
