package com.bytezone.plugins;

import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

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

  private boolean doesRequest;

  private final UploadMachine machine = new UploadMachine (this::showAlert);

  private UploadDialog uploadDialog;
  private Supplier<UploadDialog> dialogFactory = UploadStage::new;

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
    machine.setRunning (false);
    doesRequest = true;
  }

  // ---------------------------------------------------------------------------------//
  @Override
  public void deactivate ()
  // ---------------------------------------------------------------------------------//
  {
    doesRequest = false;
    machine.reset ();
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
    return machine.isRunning ();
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

    // O contexto novo substitui o do upload em curso ANTES de ser validado, e cada
    // recusa abaixo o zera: item 26 do BACKLOG-DEFEITOS.md do dm3270, preservado.
    UploadContext context = result.get ();
    machine.replaceContext (context);

    // Ler e preparar o arquivo
    try
    {
      List<String> errors = context.prepare ();
      if (!errors.isEmpty ())
      {
        showAlert (AlertLevel.ERROR,
            "Erros de validação:\n" + String.join ("\n", errors));
        machine.replaceContext (null);
        return;
      }
    }
    catch (Exception e)
    {
      showAlert (AlertLevel.ERROR,
          "Erro ao ler arquivo: " + e.getMessage ());
      logger.error ("Erro ao ler arquivo para upload", e);
      machine.replaceContext (null);
      return;
    }

    logger.info ("Upload iniciado: {} ({} linhas)",
        context.getLocalFile ().getName (), context.getTotalLines ());

    // Iniciar o fluxo: depende do modo
    PluginField commandField = findCommandField (data);
    if (commandField == null)
    {
      showAlert (AlertLevel.ERROR, "Campo de comando não encontrado na tela.");
      machine.replaceContext (null);
      return;
    }

    machine.start (commandField, data);
  }

  // ---------------------------------------------------------------------------------//
  @Override
  public void processAuto (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    machine.process (data);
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

  // ---------------------------------------------------------------------------------//
  UploadState getState ()
  // ---------------------------------------------------------------------------------//
  {
    return machine.state ();
  }

  // ---------------------------------------------------------------------------------//
  UploadContext getContext ()
  // ---------------------------------------------------------------------------------//
  {
    return machine.context ();
  }

  // ---------------------------------------------------------------------------------//
  void setState (UploadState state)
  // ---------------------------------------------------------------------------------//
  {
    machine.setState (state);
  }

  // ---------------------------------------------------------------------------------//
  void setContext (UploadContext context)
  // ---------------------------------------------------------------------------------//
  {
    machine.setContext (context);
  }

  // ---------------------------------------------------------------------------------//
  void setDoesAuto (boolean value)
  // ---------------------------------------------------------------------------------//
  {
    machine.setRunning (value);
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
