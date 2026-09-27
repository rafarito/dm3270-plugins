package com.bytezone.plugins;

import java.util.List;
import java.util.function.BiConsumer;

import com.bytezone.dm3270.commands.AIDCommand;
import com.bytezone.dm3270.plugins.PluginData;
import com.bytezone.dm3270.plugins.PluginField;
import com.bytezone.plugins.UploadDataset.UploadState;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A conversa com o ISPF durante um upload: cada tela que chega e lida no estado
 * corrente, e o comando seguinte e digitado nela. Comeca com {@link #start} e termina
 * no SAVE confirmado ou num aborto.
 *
 * O estado mora aqui, mas o enum {@link UploadState} continua aninhado no
 * {@link UploadDataset}, porque e por esse nome que os testes o alcancam. E o logger e
 * o do plugin, porque o nome do logger aparece em toda linha de log.
 */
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

  /** O que o host pergunta a cada tela, por meio do {@code doesAuto ()} do plugin. */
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

  /** Troca o contexto e zera o cao de guarda: e a costura que os testes usam. */
  // ---------------------------------------------------------------------------------//
  void setContext (UploadContext context)
  // ---------------------------------------------------------------------------------//
  {
    this.context = context;
    progress.reset ();
  }

  /**
   * Troca o contexto sem tocar em mais nada. E o que o {@code processRequest} faz ao
   * receber o arquivo do dialogo, antes de valida-lo -- ver o item 26 do
   * BACKLOG-DEFEITOS.md do dm3270.
   */
  // ---------------------------------------------------------------------------------//
  void replaceContext (UploadContext context)
  // ---------------------------------------------------------------------------------//
  {
    this.context = context;
  }

  /** Volta ao repouso, sem aviso nenhum: e a desativacao do plugin. */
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

  /** Digita o primeiro comando do upload, que depende do modo, e passa a ouvir as telas. */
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
      // Modo APPEND: ir para o final do dataset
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

  // ---------------------------------------------------------------
  // Handlers de estado
  // ---------------------------------------------------------------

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

    // O dataset ficou vazio: o Top of Data ja esta no topo da tela, entao da
    // para inserir direto, sem reposicionar.
    issueInsertCommand (data);
  }

  // ---------------------------------------------------------------------------------//
  private void handlePostBottom (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    // O BOTTOM deixa a ultima linha no rodape da tela, sem espaco abaixo dela
    // para as linhas inseridas aparecerem — reposicionar antes de inserir.
    repositionAndInsert (data);
  }

  // ---------------------------------------------------------------------------------//
  private void handlePostPosition (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    issueInsertCommand (data);
  }

  /**
   * Traz a ultima linha de dados para o topo do display com LOCATE, de modo que
   * o I<n> seguinte tenha a tela inteira livre abaixo da ancora. Sem isso o ISPF
   * insere linhas fora da area visivel e o preenchimento nao acha nada.
   */
  // ---------------------------------------------------------------------------------//
  private void repositionAndInsert (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    PluginField numberField = IspfEditScreen.findLastNumberField (data);
    PluginField commandField = IspfEditScreen.findCommandField (data);

    String lineNumber = numberField == null ? "" : IspfEditScreen.trimmed (numberField);

    if (commandField == null || !lineNumber.matches ("\\d+"))
    {
      // Sem numero de linha para ancorar (dataset vazio, por exemplo): a tela ja
      // esta no lugar certo, entao insere de onde estamos.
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

    // Procura o ULTIMO campo de numero de linha (input, col ~1, len 6)
    // para inserir as proximas linhas apos o que ja foi digitado
    PluginField numberField = IspfEditScreen.findLastNumberField (data);

    if (numberField != null)
    {
      IspfEditScreen.write (numberField, "I" + lines, data);
      data.setKey (AIDCommand.AID_ENTER);
      state = UploadState.INSERTING_CMD;
      return;
    }

    // Se nao ha linhas (dataset vazio apos DELETE ALL), usar Command "I"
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
    // Apos o comando I<n>, o ISPF insere linhas em branco
    // Precisamos preenche-las com o conteudo do arquivo
    List<PluginField> emptyFields = IspfEditScreen.findEmptyInsertLines (data);

    if (emptyFields.isEmpty ())
    {
      // O INSERT nao produziu linhas visiveis. Devolve a tela e deixa a guarda
      // de progresso encerrar se isso se repetir.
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
      // Upload concluido — salvar
      issueSaveCommand (data);
      return;
    }

    if (block.isActive ())
    {
      // Estamos no meio de um bloco rolando a tela horizontalmente.
      fillEmptyLines (data, block.recoverFields (data));
      return;
    }

    List<PluginField> emptyFields = IspfEditScreen.findEmptyInsertLines (data);

    int remaining = context.getLinesRemaining ();
    int useful = Math.min (remaining, IspfEditScreen.blockSize (data));

    // A cada ENTER o ISPF emenda UMA linha de continuacao depois da ultima linha
    // preenchida. Aceitar essa linha sozinha como se fosse um bloco faz o upload
    // andar a uma linha por ida-e-volta com o host — que era o comportamento
    // observado depois do primeiro bloco. So aproveitamos a tela quando ela
    // carrega pelo menos meio bloco, ou quando o que ha ali termina o arquivo.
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

    // Agora preenchemos o resto das colunas do bloco atual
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

    // O bloco terminou de ser escrito. Limpa o bloco e segue adiante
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

  // ---------------------------------------------------------------
  // Logica de preenchimento de linhas
  // ---------------------------------------------------------------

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
        progress.forgiveStall (); // Evitar abortar por stall durante a rolagem
      }
      else
      {
        abort ("Campo de comando não encontrado para rolar a tela (RIGHT).");
      }
    }
    else if (step == BlockCursor.Step.SCROLL_LEFT)
    {
      // Fim do bloco atual, com a tela rolada
      PluginField commandField = IspfEditScreen.findCommandField (data);
      if (commandField != null)
      {
        IspfEditScreen.write (commandField, "LEFT MAX", data);
        data.setKey (AIDCommand.AID_ENTER);
        state = UploadState.SCROLLING_LEFT;
        progress.forgiveStall (); // Evitar abortar por stall durante a rolagem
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

    // Le o contexto mesmo depois de um abort (), que o zerou: e o item 25 do
    // BACKLOG-DEFEITOS.md do dm3270, preservado e congelado pelo ScrollAbortTest.
    logger.debug ("Preenchidas {} linhas (offset {}, total enviado: {}/{})",
        block.size (), block.columnOffset (),
        context.getLinesSent (), context.getTotalLines ());
  }

  // ---------------------------------------------------------------
  // Utilitarios
  // ---------------------------------------------------------------

  /** @return false quando o upload foi abortado por falta de progresso */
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
