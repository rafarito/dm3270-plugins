package com.bytezone.plugins;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.bytezone.dm3270.plugins.PluginData;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

// Fixa o comportamento atual: aborta corretamente e lanca NPE no log de depuracao.
// -----------------------------------------------------------------------------------//
class ScrollAbortTest
// -----------------------------------------------------------------------------------//
{
  @TempDir Path tempDir;

  private final List<String> alerts = new ArrayList<> ();
  private UploadDataset plugin;

  // ---------------------------------------------------------------------------------//
  @BeforeEach
  void setUp () throws IOException
  // ---------------------------------------------------------------------------------//
  {
    Path file = tempDir.resolve ("longa.txt");
    Files.write (file, List.of ("X".repeat (90)), StandardCharsets.UTF_8);
    UploadContext ctx = new UploadContext (file.toFile (), 100, StandardCharsets.UTF_8,
        true, false, UploadContext.UploadMode.APPEND);
    ctx.prepare ();

    plugin = new UploadDataset ();
    plugin.setAlertHandler ((type, msg) -> alerts.add (type + ": " + msg));
    plugin.activate ();
    plugin.setContext (ctx);
    plugin.setState (UploadDataset.UploadState.INSERTING_CMD);
    plugin.setDoesAuto (true);
  }

  // ---------------------------------------------------------------------------------//
  @Test void losingTheCommandFieldBeforeRightAbortsThenThrows ()
  // ---------------------------------------------------------------------------------//
  {
    PluginData data = new ScreenBuilder ()
        .protectedField (0, 0, "EDIT  X.Y(Z)")
        .insertLine (3)
        .build ();

    NullPointerException e =
        assertThrows (NullPointerException.class, () -> plugin.processAuto (data));
    assertFromTheDebugLog (e);

    assertAbortedWith ("rolar a tela (RIGHT)");
  }

  // ---------------------------------------------------------------------------------//
  @Test void losingTheCommandFieldBeforeLeftAbortsThenThrows ()
  // ---------------------------------------------------------------------------------//
  {
    PluginData first = ScreenBuilder.ispfEditScreen ("EDIT  X.Y(Z)", "Columns 00001 00072")
        .insertLine (3)
        .build ();
    plugin.processAuto (first);
    assertEquals (UploadDataset.UploadState.SCROLLING_RIGHT, plugin.getState ());

    PluginData second = new ScreenBuilder ()
        .protectedField (0, 0, "EDIT  X.Y(Z)")
        .dataLine (3, "000100", "")
        .build ();

    NullPointerException e =
        assertThrows (NullPointerException.class, () -> plugin.processAuto (second));
    assertFromTheDebugLog (e);

    assertAbortedWith ("rolar a tela (LEFT)");
  }

  // ---------------------------------------------------------------------------------//
  private static void assertFromTheDebugLog (NullPointerException e)
  // ---------------------------------------------------------------------------------//
  {
    assertTrue (e.getMessage ().contains ("UploadContext.getLinesSent()"), e.getMessage ());
    assertTrue (e.getMessage ().contains ("\"this.context\" is null"), e.getMessage ());
  }

  // ---------------------------------------------------------------------------------//
  private void assertAbortedWith (String reason)
  // ---------------------------------------------------------------------------------//
  {
    assertEquals (1, alerts.size (), alerts.toString ());
    assertTrue (alerts.get (0).startsWith ("ERROR: "), alerts.get (0));
    assertTrue (alerts.get (0).contains (reason), alerts.get (0));
    assertEquals (UploadDataset.UploadState.IDLE, plugin.getState ());
    assertFalse (plugin.doesAuto ());
    assertNull (plugin.getContext ());
  }
}
