package ua.kpi.coursework.irc.settings;

import java.util.Objects;

public record DatabaseConfig(String url, String user, String password, String profile) {
    public DatabaseConfig {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("JDBC URL не може бути порожнім");
        }
        if (user == null || user.isBlank()) {
            throw new IllegalArgumentException("Користувач БД не може бути порожнім");
        }
        if (profile == null || profile.isBlank()) {
            throw new IllegalArgumentException("Профіль не може бути порожнім");
        }
    }

    @Override
    public String toString() {
        return "DatabaseConfig[url=" + url + ", user=" + user
                + ", password=" + (password == null || password.isEmpty() ? "—" : "***")
                + ", profile=" + profile + "]";
    }
}