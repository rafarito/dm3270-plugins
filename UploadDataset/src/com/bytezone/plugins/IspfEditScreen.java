package com.bytezone.plugins;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.bytezone.dm3270.plugins.PluginData;
import com.bytezone.dm3270.plugins.PluginField;

// -----------------------------------------------------------------------------------//
final class IspfEditScreen
// -----------------------------------------------------------------------------------//
{
  private static final Pattern EDIT_PATTERN = Pattern.compile (
      "(?i).*EDIT\\b.*");

  // Prefixo ISPF de linhas inseridas ainda nao confirmadas.
  static final String INSERT_PREFIX = "''''''";

  // Prefixo ISPF dos marcadores Top/Bottom of Data.
  static final String MARKER_PREFIX = "******";

  // Linha 0 e titulo e linha 1 e Command/Scroll.
  static final int FIRST_DATA_ROW = 2;

  static final int DEFAULT_BLOCK_SIZE = 20;

  // ---------------------------------------------------------------------------------//
  private IspfEditScreen ()
  // ---------------------------------------------------------------------------------//
  {
  }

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

  // Mensagem curta do ISPF fica no topo a direita (linhas 0-1, col >= 40); "" se ausente.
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

  // Deduz linhas visiveis pela maior linha da tela (suporta terminais de 32/43 linhas).
  // Piso em DEFAULT_BLOCK_SIZE evita encolher o bloco em telas esparsas (ex: dataset vazio).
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

  // Retorna o ultimo numero de linha para ancorar I<n>, ignorando insercoes pendentes.
  // Para dataset vazio, usa o 1o marcador: ISPF aceita I no Top of Data, mas nao no Bottom.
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
        if (topOfDataField == null)
          topOfDataField = field;
        continue;
      }

      if (INSERT_PREFIX.equals (value))
        continue;

      lastDataField = field;
    }

    if (lastDataField != null)
      return lastDataField;

    return topOfDataField;
  }

  // Exige prefixo '''''' alem de conteudo vazio para nao sobrescrever linhas em branco
  // ja existentes no dataset ou recem enviadas.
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

  // ---------------------------------------------------------------------------------//
  static boolean isPrefixField (PluginField field)
  // ---------------------------------------------------------------------------------//
  {
    return !field.isProtected && field.location.column <= 1
        && field.getLength () == 6 && field.location.row >= FIRST_DATA_ROW;
  }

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

  // Completa com espacos porque Field.setText nao limpa o campo (ex: "I20" sobre "000300").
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
