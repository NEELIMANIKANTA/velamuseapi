package com.vela.importer;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * An uploaded spreadsheet, CSV or Excel (.xlsx): its heading row (as simplified keys: "First name" -> "firstname")
 * and its data rows. Used by every import.
 */
public record SheetFile(Map<String, Integer> cols, List<List<String>> rows) {

    public static final long MAX_BYTES = 2L * 1024 * 1024;

    public static SheetFile read(MultipartFile file, int maxRows) throws IOException {
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("Choose a CSV or Excel file");
        if (file.getSize() > MAX_BYTES) throw new IllegalArgumentException("The file is larger than 2 MB. Split it into smaller files.");
        String name = Optional.ofNullable(file.getOriginalFilename()).orElse("").toLowerCase(Locale.ROOT);
        if (name.endsWith(".xls")) {
            throw new IllegalArgumentException("This is an old Excel file (.xls). Save it as .xlsx or CSV, then choose that file.");
        }
        byte[] bytes = file.getBytes();
        List<List<String>> all = name.endsWith(".xlsx") || Xlsx.looksLikeXlsx(bytes)
                ? Xlsx.parse(bytes)
                : Csv.parse(new String(bytes, StandardCharsets.UTF_8));
        // Skip blank rows (Excel files often have some).
        List<List<String>> kept = new ArrayList<>();
        for (List<String> r : all) if (r.stream().anyMatch(c -> c != null && !c.isBlank())) kept.add(r);
        if (kept.size() < 2) throw new IllegalArgumentException("The file needs a heading row and at least one row of data");
        if (kept.size() - 1 > maxRows) throw new IllegalArgumentException("Import at most " + maxRows + " rows at a time");
        Map<String, Integer> cols = new LinkedHashMap<>();
        List<String> head = kept.get(0);
        for (int i = 0; i < head.size(); i++) cols.putIfAbsent(Csv.key(head.get(i)), i);
        return new SheetFile(cols, kept.subList(1, kept.size()));
    }

    /** The first non-blank value under any of these headings. */
    public String get(List<String> row, String... names) {
        for (String n : names) {
            Integer i = cols.get(n);
            if (i != null && i < row.size() && row.get(i) != null && !row.get(i).isBlank()) return row.get(i).trim();
        }
        return null;
    }

    public boolean has(String... names) {
        return Arrays.stream(names).anyMatch(cols::containsKey);
    }
}
