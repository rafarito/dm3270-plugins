package com.bytezone.plugins;

import java.util.Optional;

// Abstracao do dialogo de upload para permitir testar processRequest sem JavaFX.
// -----------------------------------------------------------------------------------//
interface UploadDialog
// -----------------------------------------------------------------------------------//
{
  void setDatasetName (String name);

  Optional<UploadContext> showAndWait ();
}
