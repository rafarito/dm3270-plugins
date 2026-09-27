package com.bytezone.plugins;

/**
 * Conta as telas que chegaram sem que nenhuma linha avancasse. Sem isso, um INSERT que
 * nao produz linhas em branco faz o plugin alternar entre estados batendo ENTER
 * indefinidamente.
 */
// -----------------------------------------------------------------------------------//
final class ProgressGuard
// -----------------------------------------------------------------------------------//
{
  /**
   * Quantas telas seguidas podem chegar sem que uma unica linha avance antes de
   * desistirmos. O ciclo normal gasta ate tres (POSITIONING, INSERTING_CMD e o
   * proprio SAVING), entao seis da margem sem deixar o plugin girar em falso.
   */
  static final int MAX_STALLED_TICKS = 6;

  private int stalledTicks;
  private int lastLinesSent;

  /**
   * Registra a chegada de uma tela.
   *
   * @return false quando a tela completa {@value #MAX_STALLED_TICKS} seguidas sem
   *         progresso, e o upload deve ser abortado
   */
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

  /**
   * Perdoa as telas sem progresso acumuladas ate aqui, sem esquecer quantas linhas ja
   * foram enviadas. A rolagem horizontal gasta telas sem enviar linha nova.
   */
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
