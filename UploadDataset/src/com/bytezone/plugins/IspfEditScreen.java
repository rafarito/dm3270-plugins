package com.bytezone.plugins;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.bytezone.dm3270.plugins.PluginData;
import com.bytezone.dm3270.plugins.PluginField;

/**
 * O que o upload sabe ler de uma tela de EDIT do ISPF: se ela e uma, qual dataset
 * mostra, onde estao o campo de comando, a mensagem curta, os prefixos de linha e as
 * linhas recem inseridas, e quantas linhas cabem. Nao guarda estado: cada pergunta e
 * respondida a partir da tela que chegou.
 */
// -----------------------------------------------------------------------------------//
final class IspfEditScreen
// -----------------------------------------------------------------------------------//
{
  private static final Pattern EDIT_PATTERN = Pattern.compile (
      "(?i).*EDIT\\b.*");

  /** Prefixo que o ISPF poe nas linhas inseridas e ainda nao confirmadas. */
  static final String INSERT_PREFIX = "''''''";

  /** Prefixo dos marcadores Top of Data / Bottom of Data. */
  static final String MARKER_PREFIX = "******";

  /** Primeira linha da tela que pode conter dados (0 = titulo, 1 = Command/Scroll). */
  static final int FIRST_DATA_ROW = 2;

  /** Usado quando a tela nao permite deduzir quantas linhas cabem. */
  static final int DEFAULT_BLOCK_SIZE = 20;

  // ---------------------------------------------------------------------------------//
  private IspfEditScreen ()
  // ---------------------------------------------------------------------------------//
  {
  }

  /** Verifica se a tela atual e uma tela de EDIT do ISPF. */
  // ---------------------------------------------------------------------------------//
  static boolean isEditScreen (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    for (int i = 0; i < Math.min (10, data.screenFields.size ()); i++)
    {
      String text = data.trimField (i);
      if (EDIT_PATTERN.matcher (text).matches ())
        return true;
    }
    return false;
  }

  /** Detecta o nome do dataset a partir dos campos da tela. */
  // ---------------------------------------------------------------------------------//
  static String detectDatasetName (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    for (int i = 0; i < Math.min (5, data.screenFields.size ()); i++)
    {
      String text = data.trimField (i);
      if (text.startsWith ("EDIT") || text.startsWith ("RFEEDIT"))
      {
        String[] parts = text.split ("\\s+");
        if (parts.length >= 2)
          return parts[1];
      }
    }
    return null;
  }

  /** Encontra o campo "Command ===>" e retorna o campo de input seguinte. */
  // ---------------------------------------------------------------------------------//
  static PluginField findCommandField (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    for (int i = 0; i < data.screenFields.size () - 1; i++)
    {
      PluginField field = data.screenFields.get (i);
      String value = field.getFieldValue ();
      if (value != null && value.trim ().startsWith ("Command"))
      {
        PluginField next = data.getField (i + 1);
        if (next != null && next.isModifiable)
          return next;
      }
    }
    return null;
  }

  /**
   * Le a mensagem curta do ISPF — o texto que aparece a direita nas duas
   * primeiras linhas da tela ("Member X saved", "Save error" etc). Devolve
   * string vazia quando nao ha mensagem: nem todo ISPF emite uma.
   */
  // ---------------------------------------------------------------------------------//
  static String findShortMessage (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    String message = "";

    for (PluginField field : data.screenFields)
    {
      if (!field.isProtected || field.location.row >= FIRST_DATA_ROW
          || field.location.column < 40)
        continue;

      String value = trimmed (field);
      String lower = value.toLowerCase ();

      // Descarta os rotulos fixos do cabecalho do EDIT
      if (value.isEmpty () || lower.startsWith ("columns")
          || lower.startsWith ("col ") || lower.startsWith ("scroll"))
        continue;

      message = value;
    }

    return message;
  }

  // ---------------------------------------------------------------------------------//
  static boolean isErrorMessage (String message)
  // ---------------------------------------------------------------------------------//
  {
    String lower = message.toLowerCase ();
    return lower.contains ("error") || lower.contains ("invalid");
  }

  /**
   * Quantas linhas de dados cabem na area visivel, deduzido da maior linha
   * ocupada na tela — assim os modos de 32 e 43 linhas rendem blocos maiores em
   * vez de ficarem presos aos 20 de uma tela 24x80.
   *
   * Nunca desce abaixo de {@value #DEFAULT_BLOCK_SIZE}: numa tela esparsa (um
   * dataset recem esvaziado so tem os dois marcadores) a maior linha ocupada nao
   * diz nada sobre a altura real do terminal, e encolher o bloco ali seria
   * justamente recriar o upload linha a linha.
   */
  // ---------------------------------------------------------------------------------//
  static int blockSize (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    int maxRow = 0;
    for (PluginField field : data.screenFields)
      if (field.location.row > maxRow)
        maxRow = field.location.row;

    return Math.max (maxRow - FIRST_DATA_ROW, DEFAULT_BLOCK_SIZE);
  }

  /**
   * Encontra o ultimo campo de numero de linha (input, col ~1, len 6) na tela.
   * Marcadores (******) e linhas de insercao pendente ('''''') sao ignorados —
   * ancorar o I<n> numa delas colocaria o bloco no lugar errado. O primeiro
   * marcador e guardado como fallback para datasets vazios: o ISPF aceita o
   * comando I no "Top of Data" mas o rejeita no "Bottom of Data".
   */
  // ---------------------------------------------------------------------------------//
  static PluginField findLastNumberField (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    PluginField topOfDataField = null;
    PluginField lastDataField = null;

    for (PluginField field : data.screenFields)
    {
      if (!isPrefixField (field))
        continue;

      String value = trimmed (field);

      if (MARKER_PREFIX.equals (value))
      {
        // Guardar o primeiro marcador (Top of Data) como fallback
        if (topOfDataField == null)
          topOfDataField = field;
        continue;
      }

      if (INSERT_PREFIX.equals (value))
        continue;

      // Campo de numero regular (000100, 000200 etc.)
      lastDataField = field;
    }

    if (lastDataField != null)
      return lastDataField;

    // Nenhuma linha de dados — usar Top of Data se disponivel
    return topOfDataField;
  }

  /**
   * Encontra as linhas inseridas pelo comando I e ainda em branco. O criterio e
   * o prefixo '''''' da propria linha, e nao apenas "campo de conteudo vazio":
   * linhas em branco que ja existiam no dataset — ou que acabamos de gravar a
   * partir do arquivo — tambem tem conteudo vazio, e seriam sobrescritas com o
   * bloco seguinte, embaralhando a ordem do upload.
   */
  // ---------------------------------------------------------------------------------//
  static List<PluginField> findEmptyInsertLines (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    Map<Integer, String> prefixes = new HashMap<> ();
    List<PluginField> contentFields = new ArrayList<> ();

    for (PluginField field : data.getModifiableFields ())
    {
      if (field.location.row < FIRST_DATA_ROW)
        continue;

      if (isPrefixField (field))
        prefixes.put (field.location.row, trimmed (field));
      else if (isContentField (field))
        contentFields.add (field);
    }

    List<PluginField> emptyLines = new ArrayList<> ();

    for (PluginField field : contentFields)
    {
      if (!INSERT_PREFIX.equals (prefixes.get (field.location.row)))
        continue;

      String value = field.getFieldValue ();
      if (value == null || value.trim ().isEmpty ())
        emptyLines.add (field);
    }

    return emptyLines;
  }

  /** Campo de prefixo de linha: input de 6 posicoes na margem esquerda. */
  // ---------------------------------------------------------------------------------//
  static boolean isPrefixField (PluginField field)
  // ---------------------------------------------------------------------------------//
  {
    return !field.isProtected && field.location.column <= 1
        && field.getLength () == 6 && field.location.row >= FIRST_DATA_ROW;
  }

  /**
   * Campo de conteudo de linha: o que vem logo depois do prefixo de seis posicoes.
   * E o mesmo criterio nos dois lugares que o usam -- achar as linhas recem
   * inseridas e recuperar as linhas do bloco durante a rolagem horizontal.
   */
  // ---------------------------------------------------------------------------------//
  static boolean isContentField (PluginField field)
  // ---------------------------------------------------------------------------------//
  {
    return field.location.column > 6 && field.location.column < 15;
  }

  // ---------------------------------------------------------------------------------//
  static String trimmed (PluginField field)
  // ---------------------------------------------------------------------------------//
  {
    String value = field.getFieldValue ();
    return value == null ? "" : value.trim ();
  }

  /**
   * Escreve num campo completando com espacos ate o tamanho exato dele.
   * {@code PluginsStage.processReply} grava com {@code Field.setText(byte[])},
   * que nao apaga o campo antes: sem o preenchimento, um "I20" sobre um prefixo
   * "000300" chegaria ao ISPF como "I20300".
   */
  // ---------------------------------------------------------------------------------//
  static void write (PluginField field, String text, PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    int length = field.getLength ();
    String value = text.length () > length ? text.substring (0, length)
        : text + " ".repeat (length - text.length ());

    field.change (value, data);
  }
}
