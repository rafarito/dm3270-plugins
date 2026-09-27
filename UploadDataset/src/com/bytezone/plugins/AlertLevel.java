package com.bytezone.plugins;

/**
 * A gravidade de um aviso do upload, sem depender do JavaFX. Os nomes repetem os do
 * {@code Alert.AlertType} de proposito: o texto do aviso comeca pelo {@code toString}
 * padrao, e quem traduz para o dialogo e o {@link FxAlerts}.
 */
// -----------------------------------------------------------------------------------//
enum AlertLevel
// -----------------------------------------------------------------------------------//
{
  WARNING, ERROR, INFORMATION
}
