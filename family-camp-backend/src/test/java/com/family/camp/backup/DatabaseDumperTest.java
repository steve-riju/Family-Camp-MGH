package com.family.camp.backup;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** SQL literal and identifier quoting used by the dump. */
class DatabaseDumperTest {

    @Test
    void escapesStringLiterals() {
        StringBuilder sb = new StringBuilder();
        DatabaseDumper.appendString(sb, "O'Brien \\ line1\nline2\r\0\u001a தமிழ்");
        assertThat(sb.toString()).isEqualTo("'O\\'Brien \\\\ line1\\nline2\\r\\0\\Z தமிழ்'");
    }

    @Test
    void writesNullAndQuotesIdentifiers() {
        StringBuilder sb = new StringBuilder();
        DatabaseDumper.appendString(sb, null);
        assertThat(sb.toString()).isEqualTo("NULL");
        assertThat(DatabaseDumper.quoteIdent("we`ird")).isEqualTo("`we``ird`");
    }
}
