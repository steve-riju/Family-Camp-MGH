package com.family.camp.backup;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.sql.DataSource;

import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

/**
 * Writes a restorable SQL dump of the current schema into a ZIP, in pure Java (no mysqldump binary, no
 * credentials on a command line).
 *
 * <p>Everything is read inside one {@code START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY} on a single
 * pooled connection: InnoDB serves the rows from an MVCC snapshot, so bookings and payments keep writing while
 * the dump runs and the result is consistent across tables (no table locks, no {@code FLUSH TABLES}).
 * Rows are streamed (fetch size {@code Integer.MIN_VALUE}), so memory stays flat whatever the table size.
 *
 * <p>ZIP layout: {@code family_camp_<stamp>.sql} (complete dump; restore with one {@code mysql} command),
 * {@code tables/<table>.sql} (each table on its own: structure + rows), {@code views.sql},
 * {@code manifest.json} (row counts and SHA-256 per file) and {@code README.txt}.
 */
@Component
public class DatabaseDumper {

    /** Rows per multi-row INSERT statement. */
    static final int ROWS_PER_INSERT = 200;

    private static final Pattern DEFINER = Pattern.compile("\\sDEFINER=`[^`]*`@`[^`]*`");

    private final DataSource dataSource;
    private final ObjectMapper objectMapper;

    public DatabaseDumper(DataSource dataSource, ObjectMapper objectMapper) {
        this.dataSource = dataSource;
        this.objectMapper = objectMapper;
    }

    /** Result of a dump, for the manifest, the job status and the server log (no data values). */
    public record DumpSummary(String database, int tables, int views, long rows, Map<String, Long> rowsPerTable) {
    }

    /**
     * Dumps the database into {@code zipFile}.
     *
     * @param progress called with the number of tables finished so far (and once up-front with 0)
     * @param totalTables receives the number of tables before the first table is read
     */
    public DumpSummary dump(Path zipFile, String stamp, Instant createdAt, IntConsumer totalTables, IntConsumer progress)
            throws IOException, SQLException {
        Path fullSql = Files.createTempFile(zipFile.getParent(), "fc-dump-", ".sql");
        try (Connection con = dataSource.getConnection()) {
            boolean autoCommit = con.getAutoCommit();
            try {
                con.setAutoCommit(false);
                con.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                try (Statement st = con.createStatement()) {
                    st.execute("START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY");
                }
                DumpSummary summary = write(con, zipFile, fullSql, stamp, createdAt, totalTables, progress);
                con.commit();
                return summary;
            } catch (IOException | SQLException | RuntimeException e) {
                safeRollback(con);
                throw e;
            } finally {
                con.setAutoCommit(autoCommit);
            }
        } finally {
            Files.deleteIfExists(fullSql);
        }
    }

    private DumpSummary write(Connection con, Path zipFile, Path fullSql, String stamp, Instant createdAt,
            IntConsumer totalTables, IntConsumer progress) throws IOException, SQLException {
        String database = scalar(con, "SELECT DATABASE()");
        String timeZone = scalar(con, "SELECT @@session.time_zone");
        List<String> tables = new ArrayList<>();
        List<String> views = new ArrayList<>();
        try (Statement st = con.createStatement();
                ResultSet rs = st.executeQuery("SELECT table_name, table_type FROM information_schema.tables"
                        + " WHERE table_schema = DATABASE() ORDER BY table_name")) {
            while (rs.next()) {
                ("VIEW".equals(rs.getString(2)) ? views : tables).add(rs.getString(1));
            }
        }
        views = orderViews(con, views);
        totalTables.accept(tables.size());
        progress.accept(0);

        String header = header(database, stamp, createdAt, timeZone);
        Map<String, Long> rowsPerTable = new LinkedHashMap<>();
        Map<String, String> checksums = new LinkedHashMap<>();
        long totalRows = 0;
        String fullName = "family_camp_" + stamp + ".sql";

        try (OutputStream zipRaw = Files.newOutputStream(zipFile);
                ZipOutputStream zip = new ZipOutputStream(zipRaw, StandardCharsets.UTF_8);
                Writer full = new BufferedWriter(new OutputStreamWriter(Files.newOutputStream(fullSql), StandardCharsets.UTF_8))) {
            zip.setLevel(6);
            MessageDigest fullDigest = sha256();
            Writer fullOut = new DigestWriter(full, fullDigest);
            fullOut.write(header);

            int done = 0;
            for (String table : tables) {
                String entry = "tables/" + table + ".sql";
                zip.putNextEntry(new ZipEntry(entry));
                MessageDigest digest = sha256();
                Writer tableOut = new DigestWriter(new OutputStreamWriter(new NoCloseOutputStream(zip), StandardCharsets.UTF_8), digest);
                tableOut.write(header);
                Writer both = new TeeWriter(tableOut, fullOut);
                long rows = writeTable(con, table, both);
                both.write(footerFor(table));
                tableOut.write(FOOTER);
                tableOut.flush();
                zip.closeEntry();
                rowsPerTable.put(table, rows);
                checksums.put(entry, HexFormat.of().formatHex(digest.digest()));
                totalRows += rows;
                progress.accept(++done);
            }

            zip.putNextEntry(new ZipEntry("views.sql"));
            MessageDigest viewsDigest = sha256();
            Writer viewsOut = new DigestWriter(new OutputStreamWriter(new NoCloseOutputStream(zip), StandardCharsets.UTF_8), viewsDigest);
            viewsOut.write(header);
            Writer both = new TeeWriter(viewsOut, fullOut);
            for (String view : views) {
                writeView(con, view, both);
            }
            viewsOut.write(FOOTER);
            viewsOut.flush();
            zip.closeEntry();
            checksums.put("views.sql", HexFormat.of().formatHex(viewsDigest.digest()));

            fullOut.write(FOOTER);
            fullOut.flush();
            checksums.put(fullName, HexFormat.of().formatHex(fullDigest.digest()));

            zip.putNextEntry(new ZipEntry(fullName));
            try (InputStream in = Files.newInputStream(fullSql)) {
                in.transferTo(zip);
            }
            zip.closeEntry();

            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("database", database);
            manifest.put("createdAt", createdAt.toString());
            manifest.put("format", "MySQL 8 SQL dump (consistent snapshot)");
            manifest.put("completeDump", fullName);
            manifest.put("tables", rowsPerTable);
            manifest.put("views", views);
            manifest.put("totalRows", totalRows);
            manifest.put("sha256", checksums);
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest));
            zip.closeEntry();

            zip.putNextEntry(new ZipEntry("README.txt"));
            zip.write(readme(fullName, database, createdAt).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return new DumpSummary(database, tables.size(), views.size(), totalRows, rowsPerTable);
    }

    private long writeTable(Connection con, String table, Writer out) throws IOException, SQLException {
        String create = showCreate(con, "SHOW CREATE TABLE " + quoteIdent(table), 2);
        out.write("\n--\n-- Table " + quoteIdent(table) + "\n--\n\n");
        out.write("DROP TABLE IF EXISTS " + quoteIdent(table) + ";\n");
        out.write(create + ";\n\n");

        // Generated columns are computed by MySQL and refused in INSERTs, so they are left out (as mysqldump does).
        List<String> columns = insertableColumns(con, table);
        long rows = 0;
        if (columns.isEmpty()) {
            return rows;
        }
        String select = "SELECT " + String.join(", ", columns.stream().map(DatabaseDumper::quoteIdent).toList())
                + " FROM " + quoteIdent(table);
        try (Statement st = con.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
            st.setFetchSize(Integer.MIN_VALUE); // MySQL Connector/J: stream rows instead of buffering the table
            try (ResultSet rs = st.executeQuery(select)) {
                ResultSetMetaData md = rs.getMetaData();
                int cols = md.getColumnCount();
                int[] types = new int[cols];
                StringBuilder insert = new StringBuilder("INSERT INTO ").append(quoteIdent(table)).append(" (");
                for (int i = 1; i <= cols; i++) {
                    types[i - 1] = md.getColumnType(i);
                    insert.append(i > 1 ? ", " : "").append(quoteIdent(md.getColumnName(i)));
                }
                insert.append(") VALUES\n");
                String insertPrefix = insert.toString();
                int inBatch = 0;
                StringBuilder row = new StringBuilder(256);
                while (rs.next()) {
                    row.setLength(0);
                    row.append(inBatch == 0 ? insertPrefix : ",\n").append('(');
                    for (int i = 1; i <= cols; i++) {
                        if (i > 1) {
                            row.append(", ");
                        }
                        appendValue(row, rs, i, types[i - 1]);
                    }
                    row.append(')');
                    out.write(row.toString());
                    rows++;
                    if (++inBatch == ROWS_PER_INSERT) {
                        out.write(";\n");
                        inBatch = 0;
                    }
                }
                if (inBatch > 0) {
                    out.write(";\n");
                }
            }
        }
        return rows;
    }

    /** Columns that can be inserted, in table order: excludes VIRTUAL/STORED GENERATED columns but keeps DEFAULT_GENERATED (e.g. created_at). */
    private static List<String> insertableColumns(Connection con, String table) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (var ps = con.prepareStatement("SELECT column_name FROM information_schema.columns WHERE table_schema = DATABASE()"
                + " AND table_name = ? AND extra NOT LIKE '%VIRTUAL GENERATED%' AND extra NOT LIKE '%STORED GENERATED%'"
                + " ORDER BY ordinal_position")) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    columns.add(rs.getString(1));
                }
            }
        }
        return columns;
    }

    private void writeView(Connection con, String view, Writer out) throws IOException, SQLException {
        String create = showCreate(con, "SHOW CREATE VIEW " + quoteIdent(view), 2);
        // Drop DEFINER so the dump restores under any account (binary logging refuses foreign definers without SUPER).
        create = DEFINER.matcher(create).replaceFirst("");
        out.write("\n--\n-- View " + quoteIdent(view) + "\n--\n\n");
        out.write("DROP VIEW IF EXISTS " + quoteIdent(view) + ";\n");
        out.write(create + ";\n");
    }

    /** Puts views that other views select from first (information_schema.VIEW_TABLE_USAGE, MySQL 8.0.13+). */
    private List<String> orderViews(Connection con, List<String> views) throws SQLException {
        if (views.size() < 2) {
            return views;
        }
        Map<String, Set<String>> deps = new LinkedHashMap<>();
        views.forEach(v -> deps.put(v, new LinkedHashSet<>()));
        try (Statement st = con.createStatement();
                ResultSet rs = st.executeQuery("SELECT view_name, table_name FROM information_schema.view_table_usage"
                        + " WHERE view_schema = DATABASE() AND table_schema = DATABASE()")) {
            while (rs.next()) {
                String v = rs.getString(1);
                String t = rs.getString(2);
                if (deps.containsKey(v) && deps.containsKey(t) && !v.equals(t)) {
                    deps.get(v).add(t);
                }
            }
        }
        List<String> ordered = new ArrayList<>();
        Set<String> placed = new LinkedHashSet<>();
        while (ordered.size() < views.size()) {
            boolean progressed = false;
            for (String v : views) {
                if (!placed.contains(v) && placed.containsAll(deps.get(v))) {
                    ordered.add(v);
                    placed.add(v);
                    progressed = true;
                }
            }
            if (!progressed) { // a cycle cannot exist in MySQL; keep the remaining order as a safe fallback
                views.stream().filter(v -> !placed.contains(v)).forEach(ordered::add);
                break;
            }
        }
        return ordered;
    }

    /** Appends one value as a MySQL literal (text protocol values, so DATETIME/DATE text is not time-zone shifted). */
    static void appendValue(StringBuilder sb, ResultSet rs, int i, int type) throws SQLException {
        switch (type) {
            case Types.BIT, Types.BOOLEAN -> {
                Object v = rs.getObject(i);
                if (v == null) {
                    sb.append("NULL");
                } else if (v instanceof Boolean b) {
                    sb.append(b ? '1' : '0');
                } else if (v instanceof byte[] bytes) {
                    appendHex(sb, bytes);
                } else {
                    sb.append(v);
                }
            }
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.DECIMAL, Types.NUMERIC,
                    Types.REAL, Types.FLOAT, Types.DOUBLE -> {
                String v = rs.getString(i);
                sb.append(v == null ? "NULL" : v);
            }
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> {
                byte[] v = rs.getBytes(i);
                if (v == null) {
                    sb.append("NULL");
                } else {
                    appendHex(sb, v);
                }
            }
            default -> appendString(sb, rs.getString(i));
        }
    }

    private static void appendHex(StringBuilder sb, byte[] bytes) {
        sb.append("X'").append(HexFormat.of().formatHex(bytes)).append('\'');
    }

    /** Quotes a string literal with MySQL backslash escapes (the dump header clears NO_BACKSLASH_ESCAPES). */
    static void appendString(StringBuilder sb, String v) {
        if (v == null) {
            sb.append("NULL");
            return;
        }
        sb.append('\'');
        for (int k = 0; k < v.length(); k++) {
            char c = v.charAt(k);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '\'' -> sb.append("\\'");
                case '\0' -> sb.append("\\0");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\u001a' -> sb.append("\\Z");
                default -> sb.append(c);
            }
        }
        sb.append('\'');
    }

    static String quoteIdent(String name) {
        return '`' + name.replace("`", "``") + '`';
    }

    private static String header(String database, String stamp, Instant createdAt, String timeZone) {
        StringBuilder sb = new StringBuilder();
        sb.append("-- Family Camp Booking System database backup\n");
        sb.append("-- Database: ").append(database).append("\n");
        sb.append("-- Created (UTC): ").append(createdAt).append(" [").append(stamp).append("]\n");
        sb.append("-- Consistent snapshot (InnoDB). Restore into an EMPTY database; existing tables are replaced.\n\n");
        sb.append("SET NAMES utf8mb4;\n");
        sb.append("SET @OLD_FOREIGN_KEY_CHECKS=@@FOREIGN_KEY_CHECKS, FOREIGN_KEY_CHECKS=0;\n");
        sb.append("SET @OLD_UNIQUE_CHECKS=@@UNIQUE_CHECKS, UNIQUE_CHECKS=0;\n");
        sb.append("SET @OLD_SQL_MODE=@@SQL_MODE, SQL_MODE='NO_AUTO_VALUE_ON_ZERO';\n");
        sb.append("SET @OLD_TIME_ZONE=@@TIME_ZONE, TIME_ZONE='").append(timeZone.replace("'", "")).append("';\n");
        return sb.toString();
    }

    private static final String FOOTER = "\nSET TIME_ZONE=@OLD_TIME_ZONE;\nSET SQL_MODE=@OLD_SQL_MODE;\n"
            + "SET UNIQUE_CHECKS=@OLD_UNIQUE_CHECKS;\nSET FOREIGN_KEY_CHECKS=@OLD_FOREIGN_KEY_CHECKS;\n";

    private static String footerFor(String table) {
        return "-- end of " + quoteIdent(table) + "\n";
    }

    private static String readme(String fullName, String database, Instant createdAt) {
        return """
                Family Camp Booking System - database backup
                ============================================

                Database : %s
                Created  : %s (UTC)

                This archive contains personal data of camp participants and administrators.
                Store it somewhere private and delete copies you no longer need.

                Contents
                  %s   complete dump (all tables, rows and views)
                  tables/<name>.sql   each table on its own (structure and rows)
                  views.sql           reporting views (create after the tables)
                  manifest.json       row counts and SHA-256 checksums

                Restore (into a NEW, empty database; tables with the same names are replaced)
                  mysql -u <user> -p -e "CREATE DATABASE family_camp_restore CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci"
                  mysql -u <user> -p family_camp_restore < %s

                The dump includes flyway_schema_history, so the application starts against the restored
                database without re-running migrations.
                """.formatted(database, createdAt, fullName, fullName);
    }

    private static String scalar(Connection con, String sql) throws SQLException {
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private static String showCreate(Connection con, String sql, int column) throws SQLException {
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            if (!rs.next()) {
                throw new SQLException("No definition returned");
            }
            return rs.getString(column);
        }
    }

    private static void safeRollback(Connection con) {
        try {
            con.rollback();
        } catch (SQLException ignored) {
            // the connection is returned to the pool and reset by Hikari
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Writes to two writers (a table's own file and the complete dump). */
    private static final class TeeWriter extends Writer {
        private final Writer a;
        private final Writer b;

        TeeWriter(Writer a, Writer b) {
            this.a = a;
            this.b = b;
        }

        @Override
        public void write(char[] cbuf, int off, int len) throws IOException {
            a.write(cbuf, off, len);
            b.write(cbuf, off, len);
        }

        @Override
        public void write(String str) throws IOException {
            a.write(str);
            b.write(str);
        }

        @Override
        public void flush() throws IOException {
            a.flush();
            b.flush();
        }

        @Override
        public void close() throws IOException {
            flush();
        }
    }

    /** Encodes as UTF-8 and feeds the SHA-256 of exactly the bytes written. */
    private static final class DigestWriter extends Writer {
        private final Writer out;
        private final MessageDigest digest;

        DigestWriter(Writer out, MessageDigest digest) {
            this.out = out;
            this.digest = digest;
        }

        @Override
        public void write(char[] cbuf, int off, int len) throws IOException {
            write(new String(cbuf, off, len));
        }

        @Override
        public void write(String str) throws IOException {
            digest.update(str.getBytes(StandardCharsets.UTF_8));
            out.write(str);
        }

        @Override
        public void flush() throws IOException {
            out.flush();
        }

        @Override
        public void close() throws IOException {
            out.close();
        }
    }

    /** Lets a writer flush into the current ZIP entry without closing the whole ZIP stream. */
    private static final class NoCloseOutputStream extends OutputStream {
        private final OutputStream out;

        NoCloseOutputStream(OutputStream out) {
            this.out = out;
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
        }

        @Override
        public void flush() throws IOException {
            out.flush();
        }

        @Override
        public void close() {
            // keep the ZIP open
        }
    }
}
