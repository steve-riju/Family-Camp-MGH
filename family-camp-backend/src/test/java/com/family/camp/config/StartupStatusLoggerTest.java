package com.family.camp.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.family.camp.notification.EmailDispatcher;

class StartupStatusLoggerTest {

    private static final String KEY_SECRET = "razorpay-key-secret-value";
    private static final String WEBHOOK_SECRET = "webhook-secret-value";
    private static final String HASH_KEY = "hash-key-value";
    private static final String ADMIN_PASSWORD = "bootstrap-password-value";
    private static final String PROXY_SECRET = "proxy-secret-value";

    private static AppProperties props(String keyId, String keySecret, String webhook, String hashKey, String adminPw) {
        return new AppProperties(null, null,
                new AppProperties.Security(hashKey, 0, null, null, null, null),
                new AppProperties.BootstrapAdmin("admin_user", adminPw, null),
                null, null,
                new AppProperties.Razorpay(keyId, keySecret, webhook, null, null),
                null);
    }

    @Test
    void reportsStatesButNeverValues() throws SQLException {
        DataSource ds = mock(DataSource.class);
        Connection con = mock(Connection.class);
        when(ds.getConnection()).thenReturn(con);
        when(con.getCatalog()).thenReturn("family_camp");
        EmailDispatcher email = mock(EmailDispatcher.class);
        when(email.ready()).thenReturn(true);
        MockEnvironment env = new MockEnvironment()
                .withProperty("app.proxy.secret", PROXY_SECRET)
                .withProperty("server.address", "127.0.0.1");

        String line = new StartupStatusLogger(
                props("rzp_test_ABC123", KEY_SECRET, WEBHOOK_SECRET, HASH_KEY, ADMIN_PASSWORD), email, ds, env)
                .summary();

        assertThat(line).contains("profile=none (production defaults)", "database=connected (family_camp)",
                "razorpay keys=set (test mode)", "razorpay webhook secret=set", "email=ready", "proxy secret=set",
                "hash key=set", "bootstrap admin password=set", "secure cookies=true", "api docs=off",
                "listen address=127.0.0.1");
        assertThat(line).doesNotContain(KEY_SECRET, WEBHOOK_SECRET, HASH_KEY, ADMIN_PASSWORD, PROXY_SECRET,
                "rzp_test_ABC123", "admin_user");
    }

    @Test
    void reportsMissingSettingsAndDatabaseFailure() throws SQLException {
        DataSource ds = mock(DataSource.class);
        when(ds.getConnection()).thenThrow(new SQLException("Access denied for user 'secret_user'"));
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");
        env.setProperty("springdoc.api-docs.enabled", "true");

        String line = new StartupStatusLogger(props(null, null, null, null, null), mock(EmailDispatcher.class), ds, env)
                .summary();

        assertThat(line).contains("profile=dev", "database=NOT connected (SQLException)", "razorpay keys=missing",
                "razorpay webhook secret=missing", "email=off", "proxy secret=missing",
                "hash key=missing (random per start)", "bootstrap admin password=missing", "api docs=ON",
                "listen address=all interfaces");
        assertThat(line).doesNotContain("secret_user", "Access denied");
    }

    @Test
    void flagsLiveKeys() throws SQLException {
        DataSource ds = mock(DataSource.class);
        when(ds.getConnection()).thenReturn(mock(Connection.class));
        String line = new StartupStatusLogger(props("rzp_live_XYZ", "s", "w", "h", "p"), mock(EmailDispatcher.class), ds,
                new MockEnvironment()).summary();
        assertThat(line).contains("razorpay keys=set (LIVE mode)").doesNotContain("rzp_live_XYZ");
    }
}
