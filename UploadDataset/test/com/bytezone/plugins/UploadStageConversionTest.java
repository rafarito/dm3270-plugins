package com.bytezone.plugins;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * O que o dialogo de upload entrega a partir do que o usuario preencheu, sem abrir o
 * dialogo e sem toolkit. O charset, o truncamento e a numeracao COBOL nao tem acessor
 * no {@link UploadContext}: sao afirmados pelo efeito no {@code prepare ()}.
 */
// -----------------------------------------------------------------------------------//
class UploadStageConversionTest
// -----------------------------------------------------------------------------------//
{
  @TempDir Path tempDir;

  // ---------------------------------------------------------------------------------//
  @Test void withoutAFileThereIsNoUpload ()
  // ---------------------------------------------------------------------------------//
  {
    assertNull (UploadStage.toContext (null, "80", "UTF-8", true, true, false));
  }

  // ---------------------------------------------------------------------------------//
  @ParameterizedTest
  @CsvSource ({ "80, 80", "' 133 ', 133", "abc, 80", "'', 80", "12.5, 80" })
  void lreclFallsBackToEightyWhenItIsNotANumber (String text, int expected)
  // ---------------------------------------------------------------------------------//
  {
    File file = tempDir.resolve ("a.txt").toFile ();

    assertEquals (expected,
        UploadStage.toContext (file, text, "UTF-8", true, true, false).getLrecl ());
  }

  // ---------------------------------------------------------------------------------//
  @Test void theRadioDecidesTheMode ()
  // ---------------------------------------------------------------------------------//
  {
    File file = tempDir.resolve ("a.txt").toFile ();

    assertEquals (UploadContext.UploadMode.REPLACE,
        UploadStage.toContext (file, "80", "UTF-8", true, true, false).getMode ());
    assertEquals (UploadContext.UploadMode.APPEND,
        UploadStage.toContext (file, "80", "UTF-8", false, true, false).getMode ());
  }

  // ---------------------------------------------------------------------------------//
  @Test void theFileIsPassedThrough ()
  // ---------------------------------------------------------------------------------//
  {
    File file = tempDir.resolve ("a.txt").toFile ();

    assertSame (file,
        UploadStage.toContext (file, "80", "UTF-8", true, true, false).getLocalFile ());
  }

  // ---------------------------------------------------------------------------------//
  @ParameterizedTest
  @CsvSource ({ "UTF-8, UTF-8", "ASCII (US-ASCII), US-ASCII",
      "ISO-8859-1 (Latin-1), ISO-8859-1", "qualquer outro, UTF-8" })
  void theComboLabelBecomesACharset (String label, String charset)
  // ---------------------------------------------------------------------------------//
  {
    assertEquals (charset, UploadStage.parseCharset (label).name ());
  }

  // ---------------------------------------------------------------------------------//
  @Test void noSelectionMeansUtf8 ()
  // ---------------------------------------------------------------------------------//
  {
    assertEquals (StandardCharsets.UTF_8, UploadStage.parseCharset (null));
  }

  // ---------------------------------------------------------------------------------//
  @Test void theCharsetReachesTheFileReader () throws IOException
  // ---------------------------------------------------------------------------------//
  {
    Path path = tempDir.resolve ("latin.txt");
    Files.write (path, "AÇÃO".getBytes (StandardCharsets.ISO_8859_1));

    UploadContext ctx =
        UploadStage.toContext (path.toFile (), "80", "ISO-8859-1 (Latin-1)", true, true,
            false);
    assertTrue (ctx.prepare ().isEmpty ());

    assertEquals (List.of ("AÇÃO"), ctx.getNextBlock (1));
  }

  // ---------------------------------------------------------------------------------//
  @Test void theTruncateBoxReachesTheValidation () throws IOException
  // ---------------------------------------------------------------------------------//
  {
    Path path = tempDir.resolve ("longa.txt");
    Files.write (path, List.of ("1234567890AB"), StandardCharsets.UTF_8);

    UploadContext truncating =
        UploadStage.toContext (path.toFile (), "10", "UTF-8", true, true, false);
    assertTrue (truncating.prepare ().isEmpty ());
    assertEquals (List.of ("1234567890"), truncating.getNextBlock (1));

    UploadContext refusing =
        UploadStage.toContext (path.toFile (), "10", "UTF-8", true, false, false);
    assertEquals (1, refusing.prepare ().size ());
  }

  // ---------------------------------------------------------------------------------//
  @Test void theCobolBoxReachesTheFileReader () throws IOException
  // ---------------------------------------------------------------------------------//
  {
    Path path = tempDir.resolve ("fonte.cbl");
    Files.write (path, List.of ("000100 IDENTIFICATION DIVISION."), StandardCharsets.UTF_8);

    UploadContext ctx =
        UploadStage.toContext (path.toFile (), "80", "UTF-8", true, true, true);
    ctx.prepare ();

    assertEquals (List.of (" IDENTIFICATION DIVISION."), ctx.getNextBlock (1));
  }
}
