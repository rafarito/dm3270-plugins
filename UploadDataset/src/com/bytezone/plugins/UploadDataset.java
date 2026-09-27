package com.bytezone.plugins;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

import com.bytezone.dm3270.commands.AIDCommand;
import com.bytezone.dm3270.plugins.Plugin;
import com.bytezone.dm3270.plugins.PluginData;
import com.bytezone.dm3270.plugins.PluginField;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// -----------------------------------------------------------------------------------//
public class UploadDataset implements Plugin
// -----------------------------------------------------------------------------------//
{
  private static final Logger logger =
      LoggerFactory.getLogger (UploadDataset.class);

  /**
   * Quantas telas seguidas podem chegar sem que uma unica linha avance antes de
   * desistirmos. O ciclo normal gasta ate tres (POSITIONING, INSERTING_CMD e o
   * proprio SAVING), entao seis da margem sem deixar o plugin girar em falso.
   */
  private static final int MAX_STALLED_TICKS = 6;

  private boolean doesAuto;
  private boolean doesRequest;

  private UploadContext context;
  private UploadState state = UploadState.IDLE;
  private UploadDialog uploadDialog;
  private Supplier<UploadDialog> dialogFactory = UploadStage::new;

  private int stalledTicks;
  private int lastLinesSent;

  private List<String> currentBlock;
  private List<Integer> currentBlockRows;
  private int currentColOffset;

  // ---------------------------------------------------------------------------------//
  enum UploadState
  // ---------------------------------------------------------------------------------//
  {
    IDLE,             // Esperando o usuario ativar
    DELETING,         // DELETE ALL enviado, esperando confirmacao
    GOING_BOTTOM,     // BOTTOM enviado (modo append), esperando tela
    POSITIONING,      // LOCATE enviado para trazer a ancora ao topo da tela
    INSERTING_CMD,    // Comando INSERT enviado, esperando linhas em branco
    FILLING_LINES,    // Preenchendo linhas em branco com conteudo
    SCROLLING_RIGHT,  // Rolando a tela para a direita para textos longos
    SCROLLING_LEFT,   // Retornando a tela para a esquerda (LEFT MAX)
    SAVING,           // SAVE enviado, esperando confirmacao
    DONE              // Upload concluido
  }

  // ---------------------------------------------------------------------------------//
  @Override
  public void activate ()
  // ---------------------------------------------------------------------------------//
  {
    doesAuto = false;
    doesRequest = true;
  }

  // ---------------------------------------------------------------------------------//
  @Override
  public void deactivate ()
  // ---------------------------------------------------------------------------------//
  {
    doesAuto = false;
    doesRequest = false;
    state = UploadState.IDLE;
    context = null;
    currentBlock = null;
    currentBlockRows = null;
    currentColOffset = 0;
    resetProgress ();
  }

  // ---------------------------------------------------------------------------------//
  @Override
  public boolean doesRequest ()
  // ---------------------------------------------------------------------------------//
  {
    return doesRequest;
  }

  // ---------------------------------------------------------------------------------//
  @Override
  public boolean doesAuto ()
  // ---------------------------------------------------------------------------------//
  {
    return doesAuto;
  }

  // ---------------------------------------------------------------------------------//
  @Override
  public void processRequest (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    // Verificar se estamos numa tela de EDIT do ISPF
    if (!isEditScreen (data))
    {
      showAlert (AlertLevel.WARNING,
          "Esta tela não parece ser o ISPF EDIT.\n"
          + "Navegue até o dataset no EDIT e tente novamente.");
      return;
    }

    // Detectar nome do dataset da tela
    String datasetName = detectDatasetName (data);

    // Mostrar dialogo de configuracao
    if (uploadDialog == null)
      uploadDialog = dialogFactory.get ();

    if (datasetName != null)
      uploadDialog.setDatasetName (datasetName);

    Optional<UploadContext> result = uploadDialog.showAndWait ();
    if (!result.isPresent ())
      return;

    context = result.get ();

    // Ler e preparar o arquivo
    try
    {
      List<String> errors = context.prepare ();
      if (!errors.isEmpty ())
      {
        showAlert (AlertLevel.ERROR,
            "Erros de validação:\n" + String.join ("\n", errors));
        context = null;
        return;
      }
    }
    catch (Exception e)
    {
      showAlert (AlertLevel.ERROR,
          "Erro ao ler arquivo: " + e.getMessage ());
      logger.error ("Erro ao ler arquivo para upload", e);
      context = null;
      return;
    }

    logger.info ("Upload iniciado: {} ({} linhas)",
        context.getLocalFile ().getName (), context.getTotalLines ());

    // Iniciar o fluxo: depende do modo
    PluginField commandField = findCommandField (data);
    if (commandField == null)
    {
      showAlert (AlertLevel.ERROR, "Campo de comando não encontrado na tela.");
      context = null;
      return;
    }

    resetProgress ();
    currentBlock = null;
    currentBlockRows = null;
    currentColOffset = 0;

    if (context.getMode () == UploadContext.UploadMode.REPLACE)
    {
      // DELETE ALL NX: apaga tudo sem pedir confirmacao
      write (commandField, "DELETE ALL NX", data);
      data.setKey (AIDCommand.AID_ENTER);
      state = UploadState.DELETING;
    }
    else
    {
      // Modo APPEND: ir para o final do dataset
      write (commandField, "BOTTOM", data);
      data.setKey (AIDCommand.AID_ENTER);
      state = UploadState.GOING_BOTTOM;
    }

    doesAuto = true;
  }

  // ---------------------------------------------------------------------------------//
  @Override
  public void processAuto (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    logger.debug ("processAuto: state={}, remaining={}",
        state, context == null ? -1 : context.getLinesRemaining ());

    if (!isEditScreen (data))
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
    String message = findShortMessage (data);
    if (isErrorMessage (message))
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
    PluginField numberField = findLastNumberField (data);
    PluginField commandField = findCommandField (data);

    String lineNumber = numberField == null ? "" : IspfEditScreen.trimmed (numberField);

    if (commandField == null || !lineNumber.matches ("\\d+"))
    {
      // Sem numero de linha para ancorar (dataset vazio, por exemplo): a tela ja
      // esta no lugar certo, entao insere de onde estamos.
      issueInsertCommand (data);
      return;
    }

    write (commandField, "LOCATE " + lineNumber, data);
    data.setKey (AIDCommand.AID_ENTER);
    state = UploadState.POSITIONING;
  }

  // ---------------------------------------------------------------------------------//
  private void issueInsertCommand (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    int lines = Math.min (context.getLinesRemaining (), blockSize (data));

    // Procura o ULTIMO campo de numero de linha (input, col ~1, len 6)
    // para inserir as proximas linhas apos o que ja foi digitado
    PluginField numberField = findLastNumberField (data);

    if (numberField != null)
    {
      write (numberField, "I" + lines, data);
      data.setKey (AIDCommand.AID_ENTER);
      state = UploadState.INSERTING_CMD;
      return;
    }

    // Se nao ha linhas (dataset vazio apos DELETE ALL), usar Command "I"
    PluginField commandField = findCommandField (data);
    if (commandField == null)
    {
      abort ("Não foi encontrado campo de número nem de comando para inserir.");
      return;
    }

    write (commandField, "I" + lines, data);
    data.setKey (AIDCommand.AID_ENTER);
    state = UploadState.INSERTING_CMD;
  }

  // ---------------------------------------------------------------------------------//
  private void handlePostInsertCmd (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    // Apos o comando I<n>, o ISPF insere linhas em branco
    // Precisamos preenche-las com o conteudo do arquivo
    List<PluginField> emptyFields = findEmptyInsertLines (data);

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
    if (context.isFinished () && currentBlock == null)
    {
      // Upload concluido — salvar
      issueSaveCommand (data);
      return;
    }

    if (currentBlock != null)
    {
      // Estamos no meio de um bloco rolando a tela horizontalmente.
      // Recuperar os campos usando as linhas salvas, pois o prefixo '''''' sumiu.
      List<PluginField> blockFields = new ArrayList<> ();
      List<PluginField> allContentFields = new ArrayList<> ();
      for (PluginField field : data.getModifiableFields ())
      {
        if (IspfEditScreen.isContentField (field))
          allContentFields.add (field);
      }
      for (Integer row : currentBlockRows)
      {
        for (PluginField field : allContentFields)
        {
          if (field.location.row == row)
          {
            blockFields.add (field);
            break;
          }
        }
      }

      fillEmptyLines (data, blockFields);
      return;
    }

    List<PluginField> emptyFields = findEmptyInsertLines (data);

    int remaining = context.getLinesRemaining ();
    int useful = Math.min (remaining, blockSize (data));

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
    PluginField commandField = findCommandField (data);
    if (commandField == null)
    {
      abort ("Campo de comando não encontrado para gravar (SAVE).");
      return;
    }

    write (commandField, "SAVE", data);
    data.setKey (AIDCommand.AID_ENTER);
    state = UploadState.SAVING;
  }

  // ---------------------------------------------------------------------------------//
  private void handlePostScrollRight (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    String message = findShortMessage (data);
    if (isErrorMessage (message))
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
    String message = findShortMessage (data);
    if (isErrorMessage (message))
    {
      abort ("O ISPF recusou a rolagem para a esquerda: " + message);
      return;
    }

    // O bloco terminou de ser escrito. Limpa o bloco e segue adiante
    currentBlock = null;
    currentBlockRows = null;
    currentColOffset = 0;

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
    String message = findShortMessage (data);
    if (isErrorMessage (message))
    {
      abort ("O ISPF recusou o SAVE: " + message);
      return;
    }

    int sent = context.getLinesSent ();
    logger.info ("Upload concluido! {} linhas enviadas para o mainframe", sent);

    doesAuto = false;
    state = UploadState.DONE;
    context = null;
    currentBlock = null;
    currentBlockRows = null;
    currentColOffset = 0;
    resetProgress ();

    showAlert (AlertLevel.INFORMATION, String.format (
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
    if (currentBlock == null)
    {
      currentBlock = context.getNextBlock (emptyFields.size ());
      currentColOffset = 0;
      currentBlockRows = new ArrayList<> ();
      for (int i = 0; i < currentBlock.size () && i < emptyFields.size (); i++)
      {
        currentBlockRows.add (emptyFields.get (i).location.row);
      }
    }

    int fieldLength = emptyFields.isEmpty () ? 72 : emptyFields.get (0).getLength ();
    boolean needsScroll = false;

    // Calcular a coluna inicial real da tela do ISPF. O ISPF nao rola alem do LRECL.
    int lrecl = context.getLrecl ();
    int maxScrollOffset = Math.max (0, lrecl - fieldLength);
    int actualOffset = Math.min (currentColOffset, maxScrollOffset);

    for (int i = 0; i < currentBlock.size () && i < emptyFields.size (); i++)
    {
      String line = currentBlock.get (i);
      String chunk = "";

      if (line.length () > currentColOffset)
      {
        int end = Math.min (line.length (), actualOffset + fieldLength);
        chunk = line.substring (actualOffset, end);

        if (line.length () > currentColOffset + fieldLength)
          needsScroll = true;
      }

      // Sem padding: estas linhas foram recem inseridas pelo ISPF e estao
      // comprovadamente vazias, entao nao ha residuo para cobrir.
      emptyFields.get (i).change (chunk, data);
    }

    if (needsScroll)
    {
      PluginField commandField = findCommandField (data);
      if (commandField != null)
      {
        write (commandField, "RIGHT " + fieldLength, data);
        currentColOffset += fieldLength;
        data.setKey (AIDCommand.AID_ENTER);
        state = UploadState.SCROLLING_RIGHT;
        stalledTicks = 0; // Evitar abortar por stall durante a rolagem
      }
      else
      {
        abort ("Campo de comando não encontrado para rolar a tela (RIGHT).");
      }
    }
    else
    {
      // Fim do bloco atual
      if (currentColOffset > 0)
      {
        PluginField commandField = findCommandField (data);
        if (commandField != null)
        {
          write (commandField, "LEFT MAX", data);
          data.setKey (AIDCommand.AID_ENTER);
          state = UploadState.SCROLLING_LEFT;
          stalledTicks = 0; // Evitar abortar por stall durante a rolagem
        }
        else
        {
          abort ("Campo de comando não encontrado para rolar a tela (LEFT).");
        }
      }
      else
      {
        currentBlock = null;
        currentBlockRows = null;
        currentColOffset = 0;
        data.setKey (AIDCommand.AID_ENTER);
        state = UploadState.FILLING_LINES;
      }
    }

    logger.debug ("Preenchidas {} linhas (offset {}, total enviado: {}/{})",
        currentBlock == null ? 0 : currentBlock.size (), currentColOffset,
        context.getLinesSent (), context.getTotalLines ());
  }

  // ---------------------------------------------------------------
  // Leitura da tela ISPF EDIT, delegada ao IspfEditScreen
  // ---------------------------------------------------------------

  // ---------------------------------------------------------------------------------//
  boolean isEditScreen (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    return IspfEditScreen.isEditScreen (data);
  }

  // ---------------------------------------------------------------------------------//
  String detectDatasetName (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    return IspfEditScreen.detectDatasetName (data);
  }

  // ---------------------------------------------------------------------------------//
  PluginField findCommandField (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    return IspfEditScreen.findCommandField (data);
  }

  // ---------------------------------------------------------------------------------//
  String findShortMessage (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    return IspfEditScreen.findShortMessage (data);
  }

  // ---------------------------------------------------------------------------------//
  static boolean isErrorMessage (String message)
  // ---------------------------------------------------------------------------------//
  {
    return IspfEditScreen.isErrorMessage (message);
  }

  // ---------------------------------------------------------------------------------//
  int blockSize (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    return IspfEditScreen.blockSize (data);
  }

  // ---------------------------------------------------------------------------------//
  PluginField findLastNumberField (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    return IspfEditScreen.findLastNumberField (data);
  }

  // ---------------------------------------------------------------------------------//
  List<PluginField> findEmptyInsertLines (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    return IspfEditScreen.findEmptyInsertLines (data);
  }

  // ---------------------------------------------------------------------------------//
  static void write (PluginField field, String text, PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    IspfEditScreen.write (field, text, data);
  }

  // ---------------------------------------------------------------
  // Utilitarios
  // ---------------------------------------------------------------

  /**
   * Conta as telas que chegaram sem que nenhuma linha avancasse. Sem isso, um
   * INSERT que nao produz linhas em branco faz o plugin alternar entre estados
   * batendo ENTER indefinidamente.
   *
   * @return false quando o upload foi abortado por falta de progresso
   */
  // ---------------------------------------------------------------------------------//
  private boolean checkProgress ()
  // ---------------------------------------------------------------------------------//
  {
    int sent = context.getLinesSent ();

    if (sent > lastLinesSent)
    {
      lastLinesSent = sent;
      stalledTicks = 0;
      return true;
    }

    if (++stalledTicks >= MAX_STALLED_TICKS)
    {
      abort (String.format (
          "O upload parou de progredir (%d telas sem avançar).",
          MAX_STALLED_TICKS));
      return false;
    }

    return true;
  }

  // ---------------------------------------------------------------------------------//
  private void resetProgress ()
  // ---------------------------------------------------------------------------------//
  {
    stalledTicks = 0;
    lastLinesSent = 0;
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

    doesAuto = false;
    state = UploadState.IDLE;
    context = null;
    currentBlock = null;
    currentBlockRows = null;
    currentColOffset = 0;
    resetProgress ();

    showAlert (AlertLevel.ERROR, message.toString ());
  }

  // ---------------------------------------------------------------------------------//
  UploadState getState ()
  // ---------------------------------------------------------------------------------//
  {
    return state;
  }

  // ---------------------------------------------------------------------------------//
  UploadContext getContext ()
  // ---------------------------------------------------------------------------------//
  {
    return context;
  }

  // ---------------------------------------------------------------------------------//
  void setState (UploadState state)
  // ---------------------------------------------------------------------------------//
  {
    this.state = state;
  }

  // ---------------------------------------------------------------------------------//
  void setContext (UploadContext context)
  // ---------------------------------------------------------------------------------//
  {
    this.context = context;
    resetProgress ();
  }

  // ---------------------------------------------------------------------------------//
  void setDoesAuto (boolean value)
  // ---------------------------------------------------------------------------------//
  {
    this.doesAuto = value;
  }

  private BiConsumer<AlertLevel, String> alertHandler = FxAlerts::show;

  // ---------------------------------------------------------------------------------//
  void setDialogFactory (Supplier<UploadDialog> factory)
  // ---------------------------------------------------------------------------------//
  {
    this.dialogFactory = factory;
  }

  // ---------------------------------------------------------------------------------//
  void setAlertHandler (BiConsumer<AlertLevel, String> handler)
  // ---------------------------------------------------------------------------------//
  {
    this.alertHandler = handler;
  }

  // ---------------------------------------------------------------------------------//
  private void showAlert (AlertLevel type, String message)
  // ---------------------------------------------------------------------------------//
  {
    alertHandler.accept (type, message);
  }
}
