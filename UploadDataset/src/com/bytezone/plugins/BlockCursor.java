package com.bytezone.plugins;

import java.util.ArrayList;
import java.util.List;

import com.bytezone.dm3270.plugins.PluginData;
import com.bytezone.dm3270.plugins.PluginField;

// Rastreia um bloco em envio e suas faixas de colunas; o plugin executa a rolagem via Step.
// -----------------------------------------------------------------------------------//
final class BlockCursor
// -----------------------------------------------------------------------------------//
{
  enum Step
  {
    SCROLL_RIGHT,     // alguma linha continua alem do campo
    SCROLL_LEFT,      // o bloco acabou, mas a tela ficou rolada
    BLOCK_DONE        // o bloco acabou com a tela na margem esquerda
  }

  private List<String> lines;
  private List<Integer> rows;
  private int columnOffset;
  private int fieldLength;

  // ---------------------------------------------------------------------------------//
  boolean isActive ()
  // ---------------------------------------------------------------------------------//
  {
    return lines != null;
  }

  // ---------------------------------------------------------------------------------//
  int size ()
  // ---------------------------------------------------------------------------------//
  {
    return lines == null ? 0 : lines.size ();
  }

  // ---------------------------------------------------------------------------------//
  int columnOffset ()
  // ---------------------------------------------------------------------------------//
  {
    return columnOffset;
  }

  // ---------------------------------------------------------------------------------//
  int fieldLength ()
  // ---------------------------------------------------------------------------------//
  {
    return fieldLength;
  }

  // ---------------------------------------------------------------------------------//
  void advance ()
  // ---------------------------------------------------------------------------------//
  {
    columnOffset += fieldLength;
  }

  // ---------------------------------------------------------------------------------//
  void clear ()
  // ---------------------------------------------------------------------------------//
  {
    lines = null;
    rows = null;
    columnOffset = 0;
  }

  // Recupera campos pelas linhas de tela salvas, pois o prefixo '''''' some ao rolar.
  // ---------------------------------------------------------------------------------//
  List<PluginField> recoverFields (PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    List<PluginField> blockFields = new ArrayList<> ();
    List<PluginField> allContentFields = new ArrayList<> ();
    for (PluginField field : data.getModifiableFields ())
    {
      if (IspfEditScreen.isContentField (field))
        allContentFields.add (field);
    }
    for (Integer row : rows)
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
    return blockFields;
  }

  // ---------------------------------------------------------------------------------//
  Step fill (UploadContext context, List<PluginField> fields, PluginData data)
  // ---------------------------------------------------------------------------------//
  {
    if (lines == null)
    {
      lines = context.getNextBlock (fields.size ());
      columnOffset = 0;
      rows = new ArrayList<> ();
      for (int i = 0; i < lines.size () && i < fields.size (); i++)
      {
        rows.add (fields.get (i).location.row);
      }
    }

    fieldLength = fields.isEmpty () ? 72 : fields.get (0).getLength ();
    boolean needsScroll = false;

    // O ISPF nao rola alem do LRECL, limitando o deslocamento real da tela.
    int lrecl = context.getLrecl ();
    int maxScrollOffset = Math.max (0, lrecl - fieldLength);
    int actualOffset = Math.min (columnOffset, maxScrollOffset);

    for (int i = 0; i < lines.size () && i < fields.size (); i++)
    {
      String line = lines.get (i);
      String chunk = "";

      if (line.length () > columnOffset)
      {
        int end = Math.min (line.length (), actualOffset + fieldLength);
        chunk = line.substring (actualOffset, end);

        if (line.length () > columnOffset + fieldLength)
          needsScroll = true;
      }

      // Sem padding: linhas recem inseridas no ISPF estao vazias, sem residuo a cobrir.
      fields.get (i).change (chunk, data);
    }

    if (needsScroll)
      return Step.SCROLL_RIGHT;

    return columnOffset > 0 ? Step.SCROLL_LEFT : Step.BLOCK_DONE;
  }
}
