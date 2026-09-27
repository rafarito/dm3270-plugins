package com.bytezone.plugins;

import java.util.Optional;

/**
 * O dialogo que pergunta ao usuario o que enviar. Quem implementa em producao e o
 * {@link UploadStage}; a interface existe para que o {@code processRequest} rode num
 * teste sem abrir janela.
 */
// -----------------------------------------------------------------------------------//
interface UploadDialog
// -----------------------------------------------------------------------------------//
{
  void setDatasetName (String name);

  Optional<UploadContext> showAndWait ();
}
