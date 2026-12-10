package com.bytezone.plugins;

// Detecta travamento por telas consecutivas sem avanco de linhas (evita loop de ENTER).
// -----------------------------------------------------------------------------------//
final class ProgressGuard
// -----------------------------------------------------------------------------------//
{
  // Ciclo normal gasta ate 3 telas sem avanco (POSITIONING/INSERTING/SAVING); 6 da folga.
  static final int MAX_STALLED_TICKS = 6;

  private int stalledTicks;
  private int lastLinesSent;

  // ---------------------------------------------------------------------------------//
  boolean tick (int linesSent)
  // ---------------------------------------------------------------------------------//
  {
    if (linesSent > lastLinesSent)
    {
      lastLinesSent = linesSent;
      stalledTicks = 0;
      return true;
    }

    return ++stalledTicks < MAX_STALLED_TICKS;
  }

  // Zera apenas stalledTicks: a rolagem horizontal consome telas sem enviar novas linhas.
  // ---------------------------------------------------------------------------------//
  void forgiveStall ()
  // ---------------------------------------------------------------------------------//
  {
    stalledTicks = 0;
  }

  // ---------------------------------------------------------------------------------//
  void reset ()
  // ---------------------------------------------------------------------------------//
  {
    stalledTicks = 0;
    lastLinesSent = 0;
  }
}
