package io.github.yourimartin.gatewai.adapter.in.web.report;

import java.awt.Color;
import java.util.Locale;

import org.openpdf.text.Document;
import org.openpdf.text.DocumentException;
import org.openpdf.text.Element;
import org.openpdf.text.Font;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;

/**
 * The look every PDF report shares (the green report since Phase 4.5, the shadow
 * report since v4 D.4): fonts, colours, headings, notes and metric tables.
 */
final class ReportPdfStyle {

  static final Color GREEN = new Color(27, 94, 32);
  static final Color GREEN_HEADER = new Color(46, 125, 50);
  static final Color GRAY = new Color(90, 90, 90);
  static final Color ZEBRA = new Color(244, 248, 244);

  static final Font TITLE_FONT = new Font(Font.HELVETICA, 18, Font.BOLD, GREEN);
  static final Font SUBTITLE_FONT = new Font(Font.HELVETICA, 10, Font.NORMAL, GRAY);
  static final Font META_FONT = new Font(Font.HELVETICA, 9, Font.NORMAL, GRAY);
  static final Font H2_FONT = new Font(Font.HELVETICA, 12, Font.BOLD, GREEN);
  static final Font BODY_FONT = new Font(Font.HELVETICA, 9, Font.NORMAL, Color.DARK_GRAY);
  static final Font SMALL_FONT = new Font(Font.HELVETICA, 7, Font.ITALIC, GRAY);
  static final Font TH_FONT = new Font(Font.HELVETICA, 9, Font.BOLD, Color.WHITE);
  static final Font LABEL_FONT = new Font(Font.HELVETICA, 9, Font.NORMAL, Color.BLACK);
  static final Font VALUE_FONT = new Font(Font.HELVETICA, 9, Font.BOLD, Color.BLACK);

  private ReportPdfStyle() {
  }


  static void heading(Document doc, String text) throws DocumentException {
    Paragraph p = new Paragraph(text, H2_FONT);
    p.setSpacingBefore(14);
    p.setSpacingAfter(4);
    doc.add(p);
  }

  static Paragraph bullet(String text) {
    Paragraph p = new Paragraph(text, BODY_FONT);
    p.setIndentationLeft(12);
    p.setFirstLineIndent(-8);
    p.setSpacingAfter(3);
    return p;
  }

  static Paragraph note(String text) {
    Paragraph p = new Paragraph(text, SMALL_FONT);
    p.setSpacingAfter(4);
    return p;
  }

  static PdfPTable rule() throws DocumentException {
    PdfPTable t = new PdfPTable(1);
    t.setWidthPercentage(100);
    PdfPCell c = new PdfPCell();
    c.setFixedHeight(2.5f);
    c.setBackgroundColor(GREEN_HEADER);
    c.setBorder(0);
    t.addCell(c);
    t.setSpacingBefore(4);
    return t;
  }

  static PdfPTable metricTable() throws DocumentException {
    PdfPTable t = new PdfPTable(new float[]{3f, 2f});
    t.setWidthPercentage(100);
    t.setSpacingBefore(4);
    t.addCell(th("Metric"));
    t.addCell(th("Value"));
    return t;
  }

  static void metricRow(PdfPTable t, String label, String value, boolean zebra) {
    t.addCell(td(label, LABEL_FONT, Element.ALIGN_LEFT, zebra));
    t.addCell(td(value, VALUE_FONT, Element.ALIGN_RIGHT, zebra));
  }

  static PdfPCell th(String text) {
    PdfPCell c = new PdfPCell(new Phrase(text, TH_FONT));
    c.setBackgroundColor(GREEN_HEADER);
    c.setPadding(5);
    c.setBorderColor(Color.WHITE);
    return c;
  }

  static PdfPCell td(String text, Font font, int align, boolean zebra) {
    PdfPCell c = new PdfPCell(new Phrase(text, font));
    c.setPadding(5);
    c.setHorizontalAlignment(align);
    c.setBorderColor(new Color(220, 220, 220));
    if (zebra) {
      c.setBackgroundColor(ZEBRA);
    }
    return c;
  }

  static String fmt(double value, int decimals) {
    return String.format(Locale.US, "%,." + decimals + "f", value);
  }
}
