package com.family.camp.config;

import java.sql.Connection;
import java.util.StringJoiner;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import com.family.camp.notification.EmailDispatcher;

/**
 * Logs one line at startup saying which production settings are present, so a deployment can be checked
 * from the service log without a test booking. Only states (set / missing / mode) are logged: never a value,
 * key, password, user name or connection URL.
 */
@Component
public class StartupStatusLogger {

    private static final Logger log = LoggerFactory.getLogger(StartupStatusLogger.class);

    private final AppProperties props;
    private final EmailDispatcher email;
    private final DataSource dataSource;
    private final Environment env;

    public StartupStatusLogger(AppProperties props, EmailDispatcher email, DataSource dataSource, Environment env) {
        this.props = props;
        this.email = email;
        this.dataSource = dataSource;
        this.env = env;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void logStatus() {
        log.info("Startup configuration: {}", summary());
    }

    String summary() {
        StringJoiner s = new StringJoiner(", ");
        String[] profiles = env.getActiveProfiles();
        s.add("profile=" + (profiles.length == 0 ? "none (production defaults)" : String.join("+", profiles)));
        s.add("database=" + database());
        s.add("razorpay keys=" + razorpayKeys());
        s.add("razorpay webhook secret=" + set(props.razorpay().webhookSecret()));
        s.add("email=" + (email.ready() ? "ready" : "off (needs MAIL_PASSWORD and a sender)"));
        s.add("proxy secret=" + set(env.getProperty("app.proxy.secret")));
        s.add("hash key=" + (blank(props.security().hashKey()) ? "missing (random per start)" : "set"));
        s.add("bootstrap admin password=" + (props.bootstrapAdmin().hasInitialPassword() ? "set" : "missing"));
        s.add("secure cookies=" + props.security().secureCookies());
        s.add("api docs=" + (env.getProperty("springdoc.api-docs.enabled", Boolean.class, false) ? "ON" : "off"));
        s.add("cors origins=" + props.cors().allowedOrigins().size());
        s.add("listen address=" + env.getProperty("server.address", "all interfaces"));
        return s.toString();
    }

    private String database() {
        try (Connection c = dataSource.getConnection()) {
            return "connected (" + c.getCatalog() + ")";
        } catch (Exception e) {
            return "NOT connected (" + e.getClass().getSimpleName() + ")";
        }
    }

    private String razorpayKeys() {
        AppProperties.Razorpay r = props.razorpay();
        if (!r.configured()) {
            return "missing";
        }
        if (r.keyId().startsWith("rzp_test_")) {
            return "set (test mode)";
        }
        return r.keyId().startsWith("rzp_live_") ? "set (LIVE mode)" : "set (unrecognised key id format)";
    }

    private static String set(String value) {
        return blank(value) ? "missing" : "set";
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
