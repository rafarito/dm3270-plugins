package com.bytezone.plugins;

import java.util.List;
import java.util.function.BiConsumer;

import com.bytezone.dm3270.commands.AIDCommand;
import com.bytezone.dm3270.plugins.PluginData;
import com.bytezone.dm3270.plugins.PluginField;
import com.bytezone.plugins.UploadDataset.UploadState;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// Maquina de estados do upload; UploadState e o nome do logger permanecem em
// UploadDataset para manter compatibilidade com testes e formato dos logs.
// -----------------------------------------------------------------------------------//
final class UploadMachine
// -----------------------------------------------------------------------------------//
{
  private static final Logger logger =
      LoggerFactory.getLogger (UploadDataset.class);

  private final BiConsumer<AlertLevel, String> alerts;

  private boolean running;
  private UploadContext context;
  private UploadState state = UploadState.IDLE;

  private final ProgressGuard progress = new ProgressGuard ();

  private final BlockCursor block = new BlockCursor ();

  // ---------------------------------------------------------------------------------//
  UploadMachine (BiConsumer<AlertLevel, String> alerts)
  // ---------------------------------------------------------------------------------//
  {
    this.alerts = alerts;
  }

  // ---------------------------------------------------------------------------------//
  boolean isRunning ()
  // ---------------------------------------------------------------------------------//
  {
    return running;
  }

  // ---------------------------------------------------------------------------------//
  void setRunning (boolean running)
  // ---------------------------------------------------------------------------------//
  {
    this.running = running;
  }

  // ---------------------------------------------------------------------------------//
  UploadState state ()
  // ---------------------------------------------------------------------------------//
  {
    return state;
  }

  // ---------------------------------------------------------------------------------//
  void setState (UploadState state)
  // ---------------------------------------------------------------------------------//
  {
    this.state = state;
  }

  // ---------------------------------------------------------------------------------//
  UploadContext context ()
  // ---------------------------------------------------------------------------------//
  {
    return context;
  }

  // Usado por testes para injetar contexto ja zerando o ProgressGuard.
  // ---------------------------------------------------------------------------------//
  void setContext (UploadContext context)
  // ---------------------------------------------------------------------------------//
  {
    this.context = context;
    progress.reset ();
  }

  // Substitui apenas o contexto antes da validacao em processRequest.
  // ---------------------------------------------------------------------------------//
  void replaceContext (UploadContext context)
  // ---------------------------------------------------------------------------------//
  {
    this.context = context;
  }

  // ---------------------------------------------------------------------------------//
  void reset ()
  // ---------------------------------------------------------------------------------//
  {
    running = false;
    state = UploadState.IDLE;
    context = null;
    block.clear ();
    progress.reset ();
  }

  // ---------------------------------------------------------------------------------//
  void start (PluginField commandField, PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    progress.reset ();
    block.clear ();

    if (context.getMode () == UploadContext.UploadMode.REPLACE)
    {
      // DELETE ALL NX: apaga tudo sem pedir confirmacao
      IspfEditScreen.write (commandField, "DELETE ALL NX", data);
      data.setKey (AIDCommand.AID_ENTER);
      state = UploadState.DELETING;
    }
    else
    {
      IspfEditScreen.write (commandField, "BOTTOM", data);
      data.setKey (AIDCommand.AID_ENTER);
      state = UploadState.GOING_BOTTOM;
    }

    running = true;
  }

  // ---------------------------------------------------------------------------------//
  void process (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    logger.debug ("processAuto: state={}, remaining={}",
        state, context == null ? -1 : context.getLinesRemaining ());

    if (!IspfEditScreen.isEditScreen (data))
    {
      abort ("A tela deixou de ser o ISPF EDIT.");
      return;
    }

    if (context == null)
    {
      abort ("Estado interno inconsistente: nenhum upload em andamento.");
      return;
    }

    if (!checkProgress ())
      return;

    switch (state)
    {
      case DELETING:
        handlePostDelete (data);
        break;

      case GOING_BOTTOM:
        handlePostBottom (data);
        break;

      case POSITIONING:
        handlePostPosition (data);
        break;

      case INSERTING_CMD:
        handlePostInsertCmd (data);
        break;

      case FILLING_LINES:
        handleFillingLines (data);
        break;

      case SCROLLING_RIGHT:
        handlePostScrollRight (data);
        break;

      case SCROLLING_LEFT:
        handlePostScrollLeft (data);
        break;

      case SAVING:
        handlePostSave (data);
        break;

      default:
        abort ("Estado inesperado da maquina de upload: " + state);
        break;
    }
  }

  // ---------------------------------------------------------------------------------//
  private void handlePostDelete (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    String message = IspfEditScreen.findShortMessage (data);
    if (IspfEditScreen.isErrorMessage (message))
    {
      abort ("O ISPF recusou o DELETE ALL: " + message);
      return;
    }

    // Apos DELETE ALL, Top of Data ja esta no topo; insere sem reposicionar.
    issueInsertCommand (data);
  }

  // ---------------------------------------------------------------------------------//
  private void handlePostBottom (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    // BOTTOM deixa a ultima linha no rodape sem espaco abaixo; reposiciona antes de inserir.
    repositionAndInsert (data);
  }

  // ---------------------------------------------------------------------------------//
  private void handlePostPosition (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    issueInsertCommand (data);
  }

  // Traz a ancora ao topo com LOCATE para que I<n> crie linhas dentro da area visivel.
  // ---------------------------------------------------------------------------------//
  private void repositionAndInsert (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    PluginField numberField = IspfEditScreen.findLastNumberField (data);
    PluginField commandField = IspfEditScreen.findCommandField (data);

    String lineNumber = numberField == null ? "" : IspfEditScreen.trimmed (numberField);

    if (commandField == null || !lineNumber.matches ("\\d+"))
    {
      // Sem linha ancora (ex: dataset vazio), insere direto da posicao atual.
      issueInsertCommand (data);
      return;
    }

    IspfEditScreen.write (commandField, "LOCATE " + lineNumber, data);
    data.setKey (AIDCommand.AID_ENTER);
    state = UploadState.POSITIONING;
  }

  // ---------------------------------------------------------------------------------//
  private void issueInsertCommand (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    int lines = Math.min (context.getLinesRemaining (), IspfEditScreen.blockSize (data));

    PluginField numberField = IspfEditScreen.findLastNumberField (data);

    if (numberField != null)
    {
      IspfEditScreen.write (numberField, "I" + lines, data);
      data.setKey (AIDCommand.AID_ENTER);
      state = UploadState.INSERTING_CMD;
      return;
    }

    PluginField commandField = IspfEditScreen.findCommandField (data);
    if (commandField == null)
    {
      abort ("Não foi encontrado campo de número nem de comando para inserir.");
      return;
    }

    IspfEditScreen.write (commandField, "I" + lines, data);
    data.setKey (AIDCommand.AID_ENTER);
    state = UploadState.INSERTING_CMD;
  }

  // ---------------------------------------------------------------------------------//
  private void handlePostInsertCmd (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    List<PluginField> emptyFields = IspfEditScreen.findEmptyInsertLines (data);

    if (emptyFields.isEmpty ())
    {
      // Sem linhas visiveis: reenvia ENTER e deixa ProgressGuard encerrar se persistir.
      logger.warn ("Nenhuma linha em branco encontrada apos o INSERT");
      data.setKey (AIDCommand.AID_ENTER);
      state = UploadState.FILLING_LINES;
      return;
    }

    fillEmptyLines (data, emptyFields);
  }

  // ---------------------------------------------------------------------------------//
  private void handleFillingLines (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    if (context.isFinished () && !block.isActive ())
    {
      issueSaveCommand (data);
      return;
    }

    if (block.isActive ())
    {
      fillEmptyLines (data, block.recoverFields (data));
      return;
    }

    List<PluginField> emptyFields = IspfEditScreen.findEmptyInsertLines (data);

    int remaining = context.getLinesRemaining ();
    int useful = Math.min (remaining, IspfEditScreen.blockSize (data));

    // O ISPF abre so 1 linha nova por ENTER; so aproveita a tela se couber >= meio bloco
    // (ou o restante do arquivo), evitando envio linha a linha.
    if (emptyFields.size () >= remaining || emptyFields.size () * 2 >= useful)
      fillEmptyLines (data, emptyFields);
    else
      repositionAndInsert (data);
  }

  // ---------------------------------------------------------------------------------//
  private void issueSaveCommand (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    PluginField commandField = IspfEditScreen.findCommandField (data);
    if (commandField == null)
    {
      abort ("Campo de comando não encontrado para gravar (SAVE).");
      return;
    }

    IspfEditScreen.write (commandField, "SAVE", data);
    data.setKey (AIDCommand.AID_ENTER);
    state = UploadState.SAVING;
  }

  // ---------------------------------------------------------------------------------//
  private void handlePostScrollRight (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    String message = IspfEditScreen.findShortMessage (data);
    if (IspfEditScreen.isErrorMessage (message))
    {
      abort ("O ISPF recusou a rolagem para a direita: " + message);
      return;
    }

    handleFillingLines (data);
  }

  // ---------------------------------------------------------------------------------//
  private void handlePostScrollLeft (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    String message = IspfEditScreen.findShortMessage (data);
    if (IspfEditScreen.isErrorMessage (message))
    {
      abort ("O ISPF recusou a rolagem para a esquerda: " + message);
      return;
    }

    block.clear ();

    if (context.isFinished ())
    {
      issueSaveCommand (data);
    }
    else
    {
      repositionAndInsert (data);
    }
  }

  // ---------------------------------------------------------------------------------//
  private void handlePostSave (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    String message = IspfEditScreen.findShortMessage (data);
    if (IspfEditScreen.isErrorMessage (message))
    {
      abort ("O ISPF recusou o SAVE: " + message);
      return;
    }

    int sent = context.getLinesSent ();
    logger.info ("Upload concluido! {} linhas enviadas para o mainframe", sent);

    running = false;
    state = UploadState.DONE;
    context = null;
    block.clear ();
    progress.reset ();

    alerts.accept (AlertLevel.INFORMATION, String.format (
        "Upload concluído: %d linhas enviadas.%s", sent,
        message.isEmpty () ? "" : String.format ("%n%nISPF: %s", message)));
  }

  // ---------------------------------------------------------------------------------//
  private void fillEmptyLines (PluginData data, List<PluginField> emptyFields)
  // ---------------------------------------------------------------------------------//
  {
    BlockCursor.Step step = block.fill (context, emptyFields, data);

    if (step == BlockCursor.Step.SCROLL_RIGHT)
    {
      PluginField commandField = IspfEditScreen.findCommandField (data);
      if (commandField != null)
      {
        IspfEditScreen.write (commandField, "RIGHT " + block.fieldLength (), data);
        block.advance ();
        data.setKey (AIDCommand.AID_ENTER);
        state = UploadState.SCROLLING_RIGHT;
        progress.forgiveStall ();
      }
      else
      {
        abort ("Campo de comando não encontrado para rolar a tela (RIGHT).");
      }
    }
    else if (step == BlockCursor.Step.SCROLL_LEFT)
    {
      PluginField commandField = IspfEditScreen.findCommandField (data);
      if (commandField != null)
      {
        IspfEditScreen.write (commandField, "LEFT MAX", data);
        data.setKey (AIDCommand.AID_ENTER);
        state = UploadState.SCROLLING_LEFT;
        progress.forgiveStall ();
      }
      else
      {
        abort ("Campo de comando não encontrado para rolar a tela (LEFT).");
      }
    }
    else
    {
      block.clear ();
      data.setKey (AIDCommand.AID_ENTER);
      state = UploadState.FILLING_LINES;
    }

    // Mantido apos abort() propositalmente; ver ScrollAbortTest.
    logger.debug ("Preenchidas {} linhas (offset {}, total enviado: {}/{})",
        block.size (), block.columnOffset (),
        context.getLinesSent (), context.getTotalLines ());
  }

  // ---------------------------------------------------------------------------------//
  private boolean checkProgress ()
  // ---------------------------------------------------------------------------------//
  {
    if (progress.tick (context.getLinesSent ()))
      return true;

    abort (String.format (
        "O upload parou de progredir (%d telas sem avançar).",
        ProgressGuard.MAX_STALLED_TICKS));
    return false;
  }

  // ---------------------------------------------------------------------------------//
  private void abort (String reason)
  // ---------------------------------------------------------------------------------//
  {
    logger.warn ("Upload abortado: {}", reason);

    StringBuilder message = new StringBuilder (reason);

    if (context != null)
    {
      message.append (String.format ("%n%nLinhas enviadas: %d de %d.",
          context.getLinesSent (), context.getTotalLines ()));

      if (context.getMode () == UploadContext.UploadMode.REPLACE)
        message.append (String.format ("%nO DELETE ALL já tinha sido executado — "
            + "use CANCEL no ISPF para descartar a sessão de edição."));
    }

    running = false;
    state = UploadState.IDLE;
    context = null;
    block.clear ();
    progress.reset ();

    alerts.accept (AlertLevel.ERROR, message.toString ());
  }
}
