package com.bytezone.plugins;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.bytezone.dm3270.commands.AIDCommand;
import com.bytezone.dm3270.plugins.PluginData;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * A entrada do upload: {@code processRequest}, do clique no menu ate o primeiro
 * comando digitado. O dialogo e um duble que devolve o que o teste manda; o
 * duble e os avisos escrevem na MESMA lista, e por isso cada caso afirma tambem a
 * ordem entre perguntar ao usuario e avisa-lo.
 */
// -----------------------------------------------------------------------------------//
class UploadDatasetRequestTest
// -----------------------------------------------------------------------------------//
{
  @TempDir Path tempDir;

  private final List<String> events = new ArrayList<> ();
  private Optional<UploadContext> answer = Optional.empty ();

  private UploadDataset plugin;

  // ---------------------------------------------------------------------------------//
  @BeforeEach
  void setUp ()
  // ---------------------------------------------------------------------------------//
  {
    plugin = new UploadDataset ();
    plugin.setAlertHandler ((type, msg) -> events.add (type + ": " + msg));
    plugin.setDialogFactory (() ->
    {
      events.add ("create");
      return new RecordingDialog ();
    });
    plugin.activate ();
  }

  // ---------------------------------------------------------------------------------//
  @Nested class Refusals
  // ---------------------------------------------------------------------------------//
  {
    @Test void outsideEditWarnsWithoutOpeningTheDialog ()
    {
      PluginData data = browseScreen ();

      plugin.processRequest (data);

      assertEquals (List.of ("WARNING: Esta tela não parece ser o ISPF EDIT.\n"
          + "Navegue até o dataset no EDIT e tente novamente."), events);
      assertNothingStarted (data);
    }

    @Test void cancellingTheDialogStartsNothing ()
    {
      PluginData data = editScreen ();

      plugin.processRequest (data);

      assertEquals (List.of ("create", "name USER1.SRC(TEST)", "show"), events);
      assertNothingStarted (data);
    }

    @Test void validationErrorsAreShownAndDropTheContext () throws IOException
    {
      answer = Optional.of (context (10, false, UploadContext.UploadMode.REPLACE,
          "UMA LINHA COM MAIS DE DEZ"));
      PluginData data = editScreen ();

      plugin.processRequest (data);

      assertEquals (List.of ("create", "name USER1.SRC(TEST)", "show",
          "ERROR: Erros de validação:\nLinha 1 excede LRECL (10): comprimento 25"),
          events);
      assertNothingStarted (data);
    }

    @Test void anUnreadableFileIsShownAndDropsTheContext ()
    {
      Path missing = tempDir.resolve ("nao_existe.txt");
      answer = Optional.of (new UploadContext (missing.toFile (), 80,
          StandardCharsets.UTF_8, true, false, UploadContext.UploadMode.REPLACE));
      PluginData data = editScreen ();

      plugin.processRequest (data);

      assertEquals (4, events.size (), events.toString ());
      assertTrue (events.get (3).startsWith ("ERROR: Erro ao ler arquivo: "), events.get (3));
      assertTrue (events.get (3).contains ("nao_existe.txt"), events.get (3));
      assertNothingStarted (data);
    }

    @Test void aScreenWithoutCommandFieldIsRefusedAfterPreparing () throws IOException
    {
      UploadContext ctx = context (80, true, UploadContext.UploadMode.REPLACE, "A", "B");
      answer = Optional.of (ctx);
      PluginData data = new ScreenBuilder ().protectedField (0, 0, "EDIT  X.Y(Z)").build ();

      plugin.processRequest (data);

      assertEquals (List.of ("create", "name X.Y(Z)", "show",
          "ERROR: Campo de comando não encontrado na tela."), events);
      assertEquals (2, ctx.getTotalLines (), "o arquivo ja tinha sido lido");
      assertNothingStarted (data);
    }
  }

  // ---------------------------------------------------------------------------------//
  @Nested class Start
  // ---------------------------------------------------------------------------------//
  {
    @Test void replaceDeletesEverythingFirst () throws IOException
    {
      UploadContext ctx = context (80, true, UploadContext.UploadMode.REPLACE, "A");
      answer = Optional.of (ctx);
      PluginData data = editScreen ();

      plugin.processRequest (data);

      assertStarted (data, ctx, "DELETE ALL NX", UploadDataset.UploadState.DELETING);
    }

    @Test void appendGoesToTheBottomFirst () throws IOException
    {
      UploadContext ctx = context (80, true, UploadContext.UploadMode.APPEND, "A");
      answer = Optional.of (ctx);
      PluginData data = editScreen ();

      plugin.processRequest (data);

      assertStarted (data, ctx, "BOTTOM", UploadDataset.UploadState.GOING_BOTTOM);
    }

    @Test void aNewRequestClearsTheStallCountOfTheLastOne () throws IOException
    {
      UploadContext stale = context (80, true, UploadContext.UploadMode.REPLACE,
          "A", "B", "C");
      stale.prepare ();
      plugin.setContext (stale);
      plugin.setState (UploadDataset.UploadState.INSERTING_CMD);
      plugin.setDoesAuto (true);

      // Cinco telas estereis: mais uma e o upload antigo seria abortado
      for (int i = 0; i < 5; i++)
        plugin.processAuto (editScreen ());

      answer = Optional.of (context (80, true, UploadContext.UploadMode.REPLACE, "X"));
      plugin.processRequest (editScreen ());
      plugin.processAuto (emptyDataset ());

      assertEquals (UploadDataset.UploadState.INSERTING_CMD, plugin.getState ());
      assertTrue (plugin.doesAuto ());
      assertFalse (events.stream ().anyMatch (e -> e.startsWith ("ERROR")),
          events.toString ());
    }
  }

  // ---------------------------------------------------------------------------------//
  @Nested class DuringAnUpload
  // ---------------------------------------------------------------------------------//
  {
    private UploadContext running;

    @BeforeEach void anUploadIsRunning () throws IOException
    {
      running = context (80, true, UploadContext.UploadMode.REPLACE, "A", "B", "C");
      running.prepare ();
      plugin.setContext (running);
      plugin.setState (UploadDataset.UploadState.FILLING_LINES);
      plugin.setDoesAuto (true);
    }

    @Test void cancellingANewRequestLeavesItAlone ()
    {
      plugin.processRequest (editScreen ());

      assertSame (running, plugin.getContext ());
      assertEquals (UploadDataset.UploadState.FILLING_LINES, plugin.getState ());
      assertTrue (plugin.doesAuto ());
    }

    @Test void aRefusedNewRequestDropsTheRunningContextButNotTheState ()
        throws IOException
    {
      answer = Optional.of (context (10, false, UploadContext.UploadMode.REPLACE,
          "UMA LINHA COM MAIS DE DEZ"));

      plugin.processRequest (editScreen ());

      // O contexto do upload em andamento foi trocado pelo novo e depois zerado;
      // o estado e o doesAuto ficaram como estavam
      assertNull (plugin.getContext ());
      assertEquals (UploadDataset.UploadState.FILLING_LINES, plugin.getState ());
      assertTrue (plugin.doesAuto ());

      // e a tela seguinte encerra o upload antigo por inconsistencia
      events.clear ();
      plugin.processAuto (editScreen ());

      assertEquals (UploadDataset.UploadState.IDLE, plugin.getState ());
      assertFalse (plugin.doesAuto ());
      assertEquals (1, events.size (), events.toString ());
      assertTrue (events.get (0).startsWith (
          "ERROR: Estado interno inconsistente: nenhum upload em andamento."),
          events.get (0));
    }
  }

  // ---------------------------------------------------------------------------------//
  @Nested class TheDialog
  // ---------------------------------------------------------------------------------//
  {
    @Test void isCreatedOnceAndReused ()
    {
      plugin.processRequest (editScreen ());
      plugin.processRequest (editScreen ());

      assertEquals (List.of ("create", "name USER1.SRC(TEST)", "show",
          "name USER1.SRC(TEST)", "show"), events);
    }

    @Test void keepsTheLastNameWhenTheScreenHasNone ()
    {
      // "EDIT" sem nome e tela de EDIT, mas nao da nome de dataset nenhum:
      // o dialogo nao e avisado, e continua com o nome que tinha
      PluginData data = ScreenBuilder.ispfEditScreen ("EDIT", "Columns 00001 00072")
          .build ();

      plugin.processRequest (data);

      assertEquals (List.of ("create", "show"), events);
    }
  }

  // ---------------------------------------------------------------
  // Helpers
  // ---------------------------------------------------------------

  // ---------------------------------------------------------------------------------//
  private void assertNothingStarted (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    assertFalse (plugin.doesAuto ());
    assertEquals (UploadDataset.UploadState.IDLE, plugin.getState ());
    assertNull (plugin.getContext ());
    assertTrue (data.changedFields.isEmpty (), data.changedFields.toString ());
  }

  // ---------------------------------------------------------------------------------//
  private void assertStarted (PluginData data, UploadContext ctx, String command,
      UploadDataset.UploadState state)
  // ---------------------------------------------------------------------------------//
  {
    assertEquals (List.of ("create", "name USER1.SRC(TEST)", "show"), events);
    assertTrue (plugin.doesAuto ());
    assertEquals (state, plugin.getState ());
    assertSame (ctx, plugin.getContext ());
    assertEquals (AIDCommand.AID_ENTER, data.getKey ());

    assertEquals (1, data.changedFields.size ());
    assertSame (plugin.findCommandField (data), data.changedFields.get (0));
    assertEquals (command + " ".repeat (40 - command.length ()),
        data.changedFields.get (0).newData, "o comando cobre o campo inteiro");
  }

  // ---------------------------------------------------------------------------------//
  private UploadContext context (int lrecl, boolean truncate,
      UploadContext.UploadMode mode, String... lines) throws IOException
  // ---------------------------------------------------------------------------------//
  {
    Path file = tempDir.resolve ("upload_request.txt");
    Files.write (file, List.of (lines), StandardCharsets.UTF_8);
    return new UploadContext (file.toFile (), lrecl, StandardCharsets.UTF_8, truncate,
        false, mode);
  }

  // ---------------------------------------------------------------------------------//
  private static PluginData editScreen ()
  // ---------------------------------------------------------------------------------//
  {
    return ScreenBuilder.ispfEditScreen ("EDIT  USER1.SRC(TEST)", "Columns 00001 00072")
        .build ();
  }

  // ---------------------------------------------------------------------------------//
  private static PluginData emptyDataset ()
  // ---------------------------------------------------------------------------------//
  {
    return ScreenBuilder.ispfEditScreen ("EDIT  USER1.SRC(TEST)", "Columns 00001 00072")
        .dataLine (3, "******", "*** Top of Data ***")
        .dataLine (4, "******", "*** Bottom of Data ***")
        .build ();
  }

  // ---------------------------------------------------------------------------------//
  private static PluginData browseScreen ()
  // ---------------------------------------------------------------------------------//
  {
    return new ScreenBuilder ()
        .protectedField (0, 0, "BROWSE  USER1.SRC(TEST)")
        .protectedField (1, 0, "Command ===>")
        .inputField (1, 20, 40, "")
        .build ();
  }

  // ---------------------------------------------------------------------------------//
  private final class RecordingDialog implements UploadDialog
  // ---------------------------------------------------------------------------------//
  {
    @Override
    public void setDatasetName (String name)
    {
      events.add ("name " + name);
    }

    @Override
    public Optional<UploadContext> showAndWait ()
    {
      events.add ("show");
      return answer;
    }
  }
}
