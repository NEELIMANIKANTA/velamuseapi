package com.vela.importer;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reads the first sheet of an Excel workbook (.xlsx) as rows of text, without an extra library: an .xlsx file is a
 * zip of XML files. Text, numbers (a phone stays 5551234567, not 5.55E9), true/false and dates (as 2026-09-01) are
 * read; formulas give their last saved value. Old .xls files are not supported.
 */
final class Xlsx {

    /** Guards against a small file that unzips to something huge. */
    private static final long MAX_UNZIPPED = 40L * 1024 * 1024;
    private static final LocalDate EXCEL_EPOCH = LocalDate.of(1899, 12, 30);
    /** Excel's built-in number formats that show a date. */
    private static final Set<Integer> DATE_FORMATS = Set.of(14, 15, 16, 17, 22, 27, 30, 36, 50, 57);

    private Xlsx() {
    }

    static boolean looksLikeXlsx(byte[] bytes) {
        return bytes.length > 4 && bytes[0] == 'P' && bytes[1] == 'K' && bytes[2] == 3 && bytes[3] == 4;
    }

    static List<List<String>> parse(byte[] bytes) throws IOException {
        Map<String, byte[]> parts = unzip(bytes);
        List<String> shared = sharedStrings(parts.get("xl/sharedStrings.xml"));
        Set<Integer> dateStyles = dateStyles(parts.get("xl/styles.xml"));
        byte[] sheet = parts.get(firstSheet(parts));
        if (sheet == null) throw new IllegalArgumentException("This Excel file has no sheet to read");
        Document doc = xml(sheet);
        NodeList rows = doc.getElementsByTagNameNS("*", "row");
        List<List<String>> out = new ArrayList<>();
        int lastRow = 0;
        for (int i = 0; i < rows.getLength(); i++) {
            Element row = (Element) rows.item(i);
            int r = intAttr(row, "r", lastRow + 1);
            while (lastRow + 1 < r) {   // blank rows in between
                out.add(new ArrayList<>());
                lastRow++;
            }
            lastRow = r;
            List<String> cells = new ArrayList<>();
            NodeList cs = row.getElementsByTagNameNS("*", "c");
            int col = 0;
            for (int j = 0; j < cs.getLength(); j++) {
                Element c = (Element) cs.item(j);
                int at = c.hasAttribute("r") ? column(c.getAttribute("r")) : col;
                while (cells.size() < at) cells.add("");
                cells.add(value(c, shared, dateStyles));
                col = at + 1;
            }
            out.add(cells);
        }
        // Trailing empty rows are dropped, like a CSV export would.
        while (!out.isEmpty() && out.get(out.size() - 1).stream().allMatch(String::isBlank)) out.remove(out.size() - 1);
        return out;
    }

    private static String value(Element c, List<String> shared, Set<Integer> dateStyles) {
        String type = c.getAttribute("t");
        if ("inlineStr".equals(type)) return text(first(c, "is"));
        String v = text(first(c, "v"));
        if (v.isEmpty()) return "";
        switch (type) {
            case "s":
                try {
                    int i = Integer.parseInt(v.trim());
                    return i >= 0 && i < shared.size() ? shared.get(i) : "";
                } catch (NumberFormatException e) {
                    return "";
                }
            case "b":
                return "1".equals(v.trim()) ? "TRUE" : "FALSE";
            case "str":
            case "e":
                return v;
            default:
                try {
                    BigDecimal n = new BigDecimal(v.trim());
                    if (c.hasAttribute("s") && dateStyles.contains(intAttr(c, "s", -1)) && n.signum() > 0 && n.compareTo(BigDecimal.valueOf(2_958_465)) < 0) {
                        return EXCEL_EPOCH.plusDays(n.longValue()).toString();
                    }
                    String plain = n.stripTrailingZeros().toPlainString();
                    return plain.equals("0.0") ? "0" : plain;
                } catch (NumberFormatException e) {
                    return v;
                }
        }
    }

    private static String firstSheet(Map<String, byte[]> parts) {
        try {
            Document wb = xml(parts.get("xl/workbook.xml"));
            Element sheet = (Element) wb.getElementsByTagNameNS("*", "sheet").item(0);
            String rid = sheet == null ? null : sheet.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id");
            if (rid != null && !rid.isEmpty() && parts.get("xl/_rels/workbook.xml.rels") != null) {
                NodeList rels = xml(parts.get("xl/_rels/workbook.xml.rels")).getElementsByTagNameNS("*", "Relationship");
                for (int i = 0; i < rels.getLength(); i++) {
                    Element rel = (Element) rels.item(i);
                    if (rid.equals(rel.getAttribute("Id"))) {
                        String target = rel.getAttribute("Target");
                        if (target.startsWith("/")) return target.substring(1);
                        return "xl/" + target.replace("../", "");
                    }
                }
            }
        } catch (Exception ignored) {
            // fall back to the usual name
        }
        return "xl/worksheets/sheet1.xml";
    }

    private static List<String> sharedStrings(byte[] part) throws IOException {
        if (part == null) return List.of();
        NodeList items = xml(part).getElementsByTagNameNS("*", "si");
        List<String> out = new ArrayList<>(items.getLength());
        for (int i = 0; i < items.getLength(); i++) out.add(text(items.item(i)));
        return out;
    }

    /** The style numbers (cellXfs positions) that show a date. */
    private static Set<Integer> dateStyles(byte[] part) throws IOException {
        if (part == null) return Set.of();
        Document doc = xml(part);
        Set<Integer> customDates = new HashSet<>();
        NodeList fmts = doc.getElementsByTagNameNS("*", "numFmt");
        for (int i = 0; i < fmts.getLength(); i++) {
            Element f = (Element) fmts.item(i);
            String code = f.getAttribute("formatCode").toLowerCase(Locale.ROOT).replaceAll("\"[^\"]*\"|\\[[^]]*]", "");
            if (code.contains("d") && code.contains("y") || code.contains("m") && code.contains("y") && !code.contains("h")) {
                customDates.add(intAttr(f, "numFmtId", -1));
            }
        }
        Set<Integer> out = new HashSet<>();
        NodeList xfsList = doc.getElementsByTagNameNS("*", "cellXfs");
        if (xfsList.getLength() == 0) return out;
        NodeList xfs = ((Element) xfsList.item(0)).getElementsByTagNameNS("*", "xf");
        for (int i = 0; i < xfs.getLength(); i++) {
            int id = intAttr((Element) xfs.item(i), "numFmtId", 0);
            if (DATE_FORMATS.contains(id) || customDates.contains(id)) out.add(i);
        }
        return out;
    }

    /** "AB12" -> 27 (zero-based column). */
    static int column(String ref) {
        int n = 0;
        for (char ch : ref.toCharArray()) {
            if (ch >= 'A' && ch <= 'Z') n = n * 26 + (ch - 'A' + 1);
            else if (ch >= 'a' && ch <= 'z') n = n * 26 + (ch - 'a' + 1);
            else break;
        }
        return Math.max(0, n - 1);
    }

    private static int intAttr(Element e, String name, int dflt) {
        try {
            return e.hasAttribute(name) ? Integer.parseInt(e.getAttribute(name).trim()) : dflt;
        } catch (NumberFormatException ex) {
            return dflt;
        }
    }

    private static Element first(Element parent, String local) {
        NodeList l = parent.getElementsByTagNameNS("*", local);
        return l.getLength() == 0 ? null : (Element) l.item(0);
    }

    /** All the text under a node, skipping Excel's phonetic guides (rPh). */
    private static String text(Node n) {
        if (n == null) return "";
        StringBuilder sb = new StringBuilder();
        collect(n, sb);
        return sb.toString();
    }

    private static void collect(Node n, StringBuilder sb) {
        if (n.getNodeType() == Node.TEXT_NODE || n.getNodeType() == Node.CDATA_SECTION_NODE) {
            sb.append(n.getNodeValue());
            return;
        }
        if (n instanceof Element e && "rPh".equals(e.getLocalName())) return;
        for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) collect(c, sb);
    }

    private static Map<String, byte[]> unzip(byte[] bytes) throws IOException {
        Map<String, byte[]> parts = new HashMap<>();
        long total = 0;
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                String name = e.getName();
                if (e.isDirectory() || !(name.startsWith("xl/") && (name.endsWith(".xml") || name.endsWith(".rels")))) continue;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int r;
                while ((r = zin.read(buf)) > 0) {
                    total += r;
                    if (total > MAX_UNZIPPED) throw new IllegalArgumentException("This Excel file is too large to read. Save it as CSV instead.");
                    out.write(buf, 0, r);
                }
                parts.put(name, out.toByteArray());
            }
        } catch (java.util.zip.ZipException ex) {
            throw new IllegalArgumentException("This file isn't a readable Excel (.xlsx) file");
        }
        if (parts.isEmpty()) throw new IllegalArgumentException("This file isn't a readable Excel (.xlsx) file");
        return parts;
    }

    private static Document xml(byte[] bytes) throws IOException {
        if (bytes == null) throw new IllegalArgumentException("This Excel file is missing a part");
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            // No DTDs or outside entities: a spreadsheet must not make the server fetch or read anything else.
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            try (InputStream in = new ByteArrayInputStream(bytes)) {
                return b.parse(in);
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("This Excel file couldn't be read. Save it as CSV and try again.");
        }
    }
}
