package com.bytezone.plugins;

import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.Alert.AlertType;

/** Mostra um aviso do upload num {@link Alert}, na thread da interface. */
// -----------------------------------------------------------------------------------//
final class FxAlerts
// -----------------------------------------------------------------------------------//
{
  // ---------------------------------------------------------------------------------//
  private FxAlerts ()
  // ---------------------------------------------------------------------------------//
  {
  }

  // ---------------------------------------------------------------------------------//
  static void show (AlertLevel level, String message)
  // ---------------------------------------------------------------------------------//
  {
    Platform.runLater (() ->
    {
      Alert alert = new Alert (toAlertType (level), message);
      alert.getDialogPane ().setHeaderText (null);
      alert.showAndWait ();
    });
  }

  // ---------------------------------------------------------------------------------//
  static AlertType toAlertType (AlertLevel level)
  // ---------------------------------------------------------------------------------//
  {
    return switch (level)
    {
      case WARNING -> AlertType.WARNING;
      case ERROR -> AlertType.ERROR;
      case INFORMATION -> AlertType.INFORMATION;
    };
  }
}
