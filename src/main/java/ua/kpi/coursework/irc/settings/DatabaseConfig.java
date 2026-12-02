package ua.kpi.coursework.irc.settings;

/** Параметри підключення до PostgreSQL. Власник профілю задається окремо в {@link ProfileKey}. */
public record DatabaseConfig(String url, String user, String password) {
    public DatabaseConfig {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("JDBC URL не може бути порожнім");
        }
        if (user == null || user.isBlank()) {
            throw new IllegalArgumentException("Користувач БД не може бути порожнім");
        }
    }

    @Override
    public String toString() {
        return "DatabaseConfig[url=" + url + ", user=" + user
                + ", password=" + (password == null || password.isEmpty() ? "—" : "***") + "]";
    }
}
