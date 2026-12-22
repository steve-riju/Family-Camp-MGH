package com.family.camp.report;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * One generic table model for every report (docs/12 §3), used by both the screen and the CSV/XLSX export so the
 * exported figures always equal the on-screen figures (docs/12 §7). Money is integer paise.
 */
public final class ReportDtos {

    private ReportDtos() {
    }

    /** text | int | money | date | datetime. */
    public record Column(String key, String label, String type, boolean total) {
    }

    /** rows: one value per column (String, Long, LocalDate or OffsetDateTime; null = blank). totals: null = no row. */
    public record Section(String title, String note, List<Column> columns, List<List<Object>> rows, List<Object> totals,
            boolean truncated) {
    }

    /** A headline figure; type int or money. */
    public record Stat(String label, long value, String type) {
    }

    public record Report(String code, String title, String description, OffsetDateTime generatedAt,
            Map<String, String> filters, List<String> notes, List<Stat> stats, List<Section> sections) {
    }

    public record ReportInfo(String code, String title, String group, String description, List<String> filters) {
    }

    public record Catalog(List<ReportInfo> reports, List<LocalDate> days, List<LocalDate> nights) {
    }
}
