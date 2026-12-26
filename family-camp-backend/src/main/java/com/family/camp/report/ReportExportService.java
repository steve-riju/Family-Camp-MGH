package com.family.camp.report;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.booking.BookingExportService;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.report.ReportDtos.Column;
import com.family.camp.report.ReportDtos.Report;
import com.family.camp.report.ReportDtos.Section;
import com.family.camp.report.ReportDtos.Stat;

/**
 * CSV and XLSX exports of a report (docs/12 §4, §6): exactly the rows the screen shows, the generation time and
 * applied filters, text cells neutralised against formula injection, and every export audited (REPORT_EXPORTED)
 * with report, format, filters and row count.
 */
@Service
public class ReportExportService {

    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");
    private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH);
    private static final DateTimeFormatter CSV_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final ReportService reports;
    private final AuditService audit;

    public ReportExportService(ReportService reports, AuditService audit) {
        this.reports = reports;
        this.audit = audit;
    }

    public record Export(String fileName, String contentType, byte[] content, int rows) {
    }

    @Transactional
    public Export export(String code, ReportFilters filters, String format) {
        String fmt = format == null ? "xlsx" : format.strip().toLowerCase(Locale.ROOT);
        if (!fmt.equals("xlsx") && !fmt.equals("csv")) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("format", "Use xlsx or csv"));
        }
        Report r = reports.run(code, filters);
        int rows = r.sections().stream().mapToInt(s -> s.rows().size()).sum();
        byte[] content = fmt.equals("csv") ? csv(r) : xlsx(r);

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("report", r.code());
        after.put("format", fmt);
        after.put("filters", r.filters());
        after.put("rows", rows);
        audit.recordAdmin(AuditAction.REPORT_EXPORTED, "report", r.code(), null, null, after);

        String name = "family-camp-" + r.code() + "-" + r.generatedAt().format(FILE_STAMP) + "." + fmt;
        return new Export(name, fmt.equals("csv") ? "text/csv; charset=UTF-8"
                : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", content, rows);
    }

    // ------------------------------------------------------------------ CSV

    static byte[] csv(Report r) {
        StringBuilder out = new StringBuilder("\uFEFF"); // BOM so Excel reads UTF-8 (Tamil names)
        line(out, List.of(r.title()));
        line(out, List.of("Generated", r.generatedAt().format(SHOWN) + " IST"));
        r.filters().forEach((k, v) -> line(out, List.of(k, BookingExportService.safe(v))));
        r.notes().forEach(n -> line(out, List.of(n)));
        for (Section s : r.sections()) {
            out.append("\r\n");
            line(out, List.of(s.title()));
            if (s.note() != null) {
                line(out, List.of(s.note()));
            }
            line(out, s.columns().stream().map(Column::label).toList());
            for (List<Object> row : s.rows()) {
                line(out, cells(s.columns(), row));
            }
            if (s.totals() != null) {
                line(out, cells(s.columns(), s.totals()));
            }
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static List<String> cells(List<Column> columns, List<Object> row) {
        return java.util.stream.IntStream.range(0, columns.size()).mapToObj(i -> {
            Object v = row.get(i);
            if (v == null) {
                return "";
            }
            return switch (columns.get(i).type()) {
                case "money" -> v instanceof Long l ? String.format(Locale.ROOT, "%.2f", l / 100.0) : v.toString();
                case "datetime" -> v instanceof OffsetDateTime t ? t.format(CSV_TIME) : v.toString();
                case "int", "date" -> v.toString();
                default -> BookingExportService.safe(v.toString());
            };
        }).toList();
    }

    private static void line(StringBuilder out, List<String> values) {
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            String v = values.get(i) == null ? "" : values.get(i);
            if (v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")) {
                v = "\"" + v.replace("\"", "\"\"") + "\"";
            }
            out.append(v);
        }
        out.append("\r\n");
    }

    // ------------------------------------------------------------------ XLSX

    private static byte[] xlsx(Report r) {
        try (SXSSFWorkbook wb = new SXSSFWorkbook(200)) {
            Styles st = new Styles(wb);
            Sheet info = wb.createSheet("Report");
            info.setColumnWidth(0, 34 * 256);
            info.setColumnWidth(1, 60 * 256);
            int n = 0;
            Row title = info.createRow(n++);
            text(title, 0, r.title()).setCellStyle(st.bold);
            pair(info, n++, "Generated", r.generatedAt().format(SHOWN) + " IST");
            for (Map.Entry<String, String> e : r.filters().entrySet()) {
                pair(info, n++, e.getKey(), e.getValue());
            }
            n++;
            for (Stat s : r.stats()) {
                Row row = info.createRow(n++);
                text(row, 0, s.label());
                if (s.type().equals("money")) {
                    money(row, 1, st, s.value());
                } else {
                    row.createCell(1).setCellValue(s.value());
                }
            }
            n++;
            for (String note : r.notes()) {
                text(info.createRow(n++), 0, note);
            }

            Set<String> names = new HashSet<>(Set.of("report"));
            for (Section s : r.sections()) {
                writeSection(wb, st, sheetName(s.title(), names), s);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void writeSection(SXSSFWorkbook wb, Styles st, String name, Section s) {
        Sheet sh = wb.createSheet(name);
        List<Column> cols = s.columns();
        Row head = sh.createRow(0);
        for (int c = 0; c < cols.size(); c++) {
            text(head, c, cols.get(c).label()).setCellStyle(st.header);
            sh.setColumnWidth(c, Math.min(60, Math.max(12, cols.get(c).label().length() + 4)) * 256);
        }
        sh.createFreezePane(0, 1);
        int n = 1;
        for (List<Object> row : s.rows()) {
            values(sh.createRow(n++), cols, row, st, false);
        }
        if (n > 1) {
            sh.setAutoFilter(new CellRangeAddress(0, n - 1, 0, cols.size() - 1));
        }
        if (s.totals() != null) {
            values(sh.createRow(n++), cols, s.totals(), st, true);
        }
        if (s.note() != null) {
            text(sh.createRow(n + 1), 0, s.note());
        }
    }

    private static void values(Row row, List<Column> cols, List<Object> values, Styles st, boolean bold) {
        for (int c = 0; c < cols.size(); c++) {
            Object v = values.get(c);
            if (v == null) {
                continue;
            }
            Cell cell;
            switch (cols.get(c).type()) {
                case "money" -> cell = v instanceof Long m ? money(row, c, st, m) : text(row, c, v.toString());
                case "int" -> {
                    if (v instanceof Long i) {
                        cell = row.createCell(c);
                        cell.setCellValue(i);
                    } else {
                        cell = text(row, c, v.toString());
                    }
                }
                // A totals row puts the label "Total" in the first column, which may be a date column: write it as text.
                case "date" -> {
                    if (v instanceof LocalDate d) {
                        cell = row.createCell(c);
                        cell.setCellValue(d);
                        cell.setCellStyle(st.date);
                    } else {
                        cell = text(row, c, v.toString());
                    }
                }
                case "datetime" -> {
                    if (v instanceof OffsetDateTime t) {
                        cell = row.createCell(c);
                        cell.setCellValue(t.toLocalDateTime());
                        cell.setCellStyle(st.dateTime);
                    } else {
                        cell = text(row, c, v.toString());
                    }
                }
                default -> cell = text(row, c, v.toString());
            }
            if (bold && !cols.get(c).type().equals("money")) {
                cell.setCellStyle(st.bold);
            }
        }
    }

    private static void pair(Sheet sh, int r, String k, String v) {
        Row row = sh.createRow(r);
        text(row, 0, k);
        text(row, 1, v);
    }

    private static Cell text(Row row, int c, String value) {
        Cell cell = row.createCell(c);
        cell.setCellValue(BookingExportService.safe(value));
        return cell;
    }

    private static Cell money(Row row, int c, Styles st, long paise) {
        Cell cell = row.createCell(c);
        cell.setCellValue(paise / 100.0);
        cell.setCellStyle(st.money);
        return cell;
    }

    /** Excel sheet names: at most 31 characters, no []:*?/\ and unique (case-insensitive). */
    static String sheetName(String title, Set<String> used) {
        String base = title.replaceAll("[\\[\\]:*?/\\\\]", " ").strip();
        base = base.length() > 31 ? base.substring(0, 31).strip() : base;
        String name = base;
        for (int i = 2; used.contains(name.toLowerCase(Locale.ROOT)); i++) {
            String suffix = " (" + i + ")";
            name = (base.length() + suffix.length() > 31 ? base.substring(0, 31 - suffix.length()) : base) + suffix;
        }
        used.add(name.toLowerCase(Locale.ROOT));
        return name;
    }

    private static final class Styles {
        final CellStyle header;
        final CellStyle bold;
        final CellStyle money;
        final CellStyle date;
        final CellStyle dateTime;

        Styles(SXSSFWorkbook wb) {
            Font boldFont = wb.createFont();
            boldFont.setBold(true);
            header = wb.createCellStyle();
            header.setFont(boldFont);
            header.setWrapText(true);
            bold = wb.createCellStyle();
            bold.setFont(boldFont);
            money = wb.createCellStyle();
            money.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
            date = wb.createCellStyle();
            date.setDataFormat(wb.createDataFormat().getFormat("dd-mmm-yyyy"));
            dateTime = wb.createCellStyle();
            dateTime.setDataFormat(wb.createDataFormat().getFormat("dd-mmm-yyyy hh:mm"));
        }
    }
}
