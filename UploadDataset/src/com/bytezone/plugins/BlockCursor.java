package com.bytezone.plugins;

import java.util.ArrayList;
import java.util.List;

import com.bytezone.dm3270.plugins.PluginData;
import com.bytezone.dm3270.plugins.PluginField;

/**
 * O bloco de linhas em envio. Guarda as linhas tiradas do arquivo, as linhas de tela
 * em que elas foram parar e a coluna ate onde ja foram digitadas, e sabe digitar a
 * proxima faixa de colunas. Quando uma linha nao cabe no campo, o bloco e digitado em
 * faixas, com a tela rolada para a direita entre uma e outra.
 *
 * Quem decide o comando que vem depois -- RIGHT, LEFT MAX ou o ENTER que confirma o
 * bloco -- e o plugin, a partir do {@link Step} devolvido.
 */
// -----------------------------------------------------------------------------------//
final class BlockCursor
// -----------------------------------------------------------------------------------//
{
  /** O que falta fazer depois de digitar uma faixa. */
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

  /** A largura do campo de conteudo na ultima faixa digitada, que e o passo do RIGHT. */
  // ---------------------------------------------------------------------------------//
  int fieldLength ()
  // ---------------------------------------------------------------------------------//
  {
    return fieldLength;
  }

  /** Registra que a tela foi rolada uma largura de campo para a direita. */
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

  /**
   * Os campos de conteudo das linhas do bloco, numa tela ja rolada. O prefixo ''''''
   * some depois da primeira faixa, entao as linhas sao achadas pelo numero da linha
   * de tela guardado quando o bloco comecou.
   */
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

  /**
   * Digita a faixa de colunas corrente de cada linha do bloco no campo correspondente.
   * Sem bloco em andamento, tira do arquivo um bloco novo do tamanho dos campos.
   */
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

    // Calcular a coluna inicial real da tela do ISPF. O ISPF nao rola alem do LRECL.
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

      // Sem padding: estas linhas foram recem inseridas pelo ISPF e estao
      // comprovadamente vazias, entao nao ha residuo para cobrir.
      fields.get (i).change (chunk, data);
    }

    if (needsScroll)
      return Step.SCROLL_RIGHT;

    return columnOffset > 0 ? Step.SCROLL_LEFT : Step.BLOCK_DONE;
  }
}
