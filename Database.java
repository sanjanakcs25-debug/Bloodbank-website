/* ==========================================================
   Database.java - ALL the SQL of the project is in this file.
   It uses JDBC to talk to MySQL.
   ========================================================== */

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

public class Database {

    /* ---------- data models (one record = one table row) ---------- */
    record Donor(String id, String name, int age, String gender, String phone,
                 String addr, String group, String last) {}

    record Donation(String id, String donorId, String name, String group,
                    String date, int units) {}

    record Request(String id, String patient, String hospital, String group, int units,
                   String contact, String urgency, String status, String date) {}

    /* ---------- connection ---------- */
    static Connection connect() throws SQLException {
    String url = System.getenv("DB_URL");
    String user = System.getenv("DB_USER");
    String pass = System.getenv("DB_PASSWORD");
    if (url == null) {
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(Path.of("db.properties"))) {
            p.load(in);
        } catch (IOException e) {
            throw new SQLException("Cannot read db.properties: " + e.getMessage());
        }
        url = p.getProperty("db.url");
        user = p.getProperty("db.user");
        pass = p.getProperty("db.password");
    }
    return DriverManager.getConnection(url, user, pass);
}

    /* Fills the ? marks safely. This prevents SQL injection. */
    private static PreparedStatement prepare(Connection c, String sql, Object... values) throws SQLException {
        PreparedStatement ps = c.prepareStatement(sql);
        for (int i = 0; i < values.length; i++) ps.setObject(i + 1, values[i]);
        return ps;
    }

    /* Runs INSERT / UPDATE / DELETE and returns the number of rows changed. */
    private static int run(Connection c, String sql, Object... values) throws SQLException {
        try (PreparedStatement ps = prepare(c, sql, values)) {
            return ps.executeUpdate();
        }
    }

    private static int run(String sql, Object... values) throws SQLException {
        try (Connection c = connect()) {
            return run(c, sql, values);
        }
    }

    /* ---------- login ---------- */
    static boolean validLogin(String email, String phone) throws SQLException {
        try (Connection c = connect();
             PreparedStatement ps = prepare(c, "SELECT 1 FROM admins WHERE email = ? AND phone = ?", email, phone);
             ResultSet r = ps.executeQuery()) {
            return r.next();
        }
    }

    /* ---------- reading ---------- */
    static Map<String, Integer> stock() throws SQLException {
        Map<String, Integer> map = new HashMap<>();
        try (Connection c = connect();
             PreparedStatement ps = prepare(c, "SELECT blood_group, units FROM blood_stock");
             ResultSet r = ps.executeQuery()) {
            while (r.next()) map.put(r.getString(1), r.getInt(2));
        }
        return map;
    }

    static List<Donor> donors() throws SQLException {
        List<Donor> list = new ArrayList<>();
        try (Connection c = connect();
             PreparedStatement ps = prepare(c, "SELECT id, name, age, gender, phone, address, blood_group, "
                 + "last_donated FROM donors ORDER BY LENGTH(id), id");
             ResultSet r = ps.executeQuery()) {
            while (r.next()) {
                String last = r.getString(8);
                list.add(new Donor(r.getString(1), r.getString(2), r.getInt(3), r.getString(4),
                    r.getString(5), r.getString(6), r.getString(7), last == null ? "" : last));
            }
        }
        return list;
    }

    static List<Donation> donations() throws SQLException {
        List<Donation> list = new ArrayList<>();
        try (Connection c = connect();
             PreparedStatement ps = prepare(c, "SELECT id, donor_id, donor_name, blood_group, donation_date, units "
                 + "FROM donations ORDER BY LENGTH(id), id");
             ResultSet r = ps.executeQuery()) {
            while (r.next()) {
                list.add(new Donation(r.getString(1), r.getString(2), r.getString(3),
                    r.getString(4), r.getString(5), r.getInt(6)));
            }
        }
        return list;
    }

    static List<Request> requests() throws SQLException {
        List<Request> list = new ArrayList<>();
        try (Connection c = connect();
             PreparedStatement ps = prepare(c, "SELECT id, patient, hospital, blood_group, units, contact, "
                 + "urgency, status, request_date FROM requests ORDER BY LENGTH(id), id");
             ResultSet r = ps.executeQuery()) {
            while (r.next()) {
                list.add(new Request(r.getString(1), r.getString(2), r.getString(3), r.getString(4),
                    r.getInt(5), r.getString(6), r.getString(7), r.getString(8), r.getString(9)));
            }
        }
        return list;
    }

    /* ---------- donors ---------- */
    static void addDonor(Donor d) throws SQLException {
        run("INSERT INTO donors (id, name, age, gender, phone, address, blood_group, last_donated) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            d.id(), d.name(), d.age(), d.gender(), d.phone(), d.addr(), d.group(), dateOrNull(d.last()));
    }

    static void updateDonor(Donor d) throws SQLException {
        run("UPDATE donors SET name = ?, age = ?, gender = ?, phone = ?, address = ?, blood_group = ?, "
            + "last_donated = ? WHERE id = ?",
            d.name(), d.age(), d.gender(), d.phone(), d.addr(), d.group(), dateOrNull(d.last()), d.id());
    }

    static void deleteDonor(String id) throws SQLException {
        run("DELETE FROM donors WHERE id = ?", id);
    }

    private static String dateOrNull(String s) { return s.isEmpty() ? null : s; }

    /* ---------- requests ---------- */
    static void addRequest(Request q) throws SQLException {
        run("INSERT INTO requests (id, patient, hospital, blood_group, units, contact, urgency, status, request_date) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            q.id(), q.patient(), q.hospital(), q.group(), q.units(), q.contact(),
            q.urgency(), q.status(), q.date());
    }

    static void rejectRequest(String id) throws SQLException {
        run("UPDATE requests SET status = 'Rejected' WHERE id = ? AND status = 'Pending'", id);
    }

    /* Reduce stock AND mark approved. Both happen, or neither (a "transaction").
       Returns false if there is not enough stock. */
    static boolean approveRequest(Request q) throws SQLException {
        try (Connection c = connect()) {
            c.setAutoCommit(false);   // closing without commit() cancels the changes
            int marked = run(c, "UPDATE requests SET status = 'Approved' WHERE id = ? AND status = 'Pending'", q.id());
            int reduced = run(c, "UPDATE blood_stock SET units = units - ? WHERE blood_group = ? AND units >= ?",
                q.units(), q.group(), q.units());
            if (marked != 1 || reduced != 1) {
                c.rollback();
                return false;
            }
            c.commit();
            return true;
        }
    }

    /* ---------- donations ---------- */
    static void addDonation(Donation n) throws SQLException {
        try (Connection c = connect()) {
            c.setAutoCommit(false);
            try {
                run(c, "INSERT INTO donations (id, donor_id, donor_name, blood_group, donation_date, units) "
                    + "VALUES (?, ?, ?, ?, ?, ?)",
                    n.id(), n.donorId(), n.name(), n.group(), n.date(), n.units());
                run(c, "UPDATE blood_stock SET units = units + ? WHERE blood_group = ?", n.units(), n.group());
                // only move "last donated" forward, never back to an older date
                run(c, "UPDATE donors SET last_donated = ? WHERE id = ? "
                    + "AND (last_donated IS NULL OR last_donated < ?)", n.date(), n.donorId(), n.date());
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        }
    }

    /* ---------- reset: runs the SAMPLE DATA part of database.sql ---------- */
    static void reset() throws SQLException, IOException {
        String file = Files.readString(Path.of("database.sql"), StandardCharsets.UTF_8);
        int start = file.indexOf("-- SAMPLE DATA");
        if (start < 0) throw new IOException("'-- SAMPLE DATA' line is missing in database.sql");
        String script = file.substring(start).lines()
            .filter(line -> !line.trim().startsWith("--"))
            .collect(Collectors.joining("\n"));
        try (Connection c = connect()) {
            c.setAutoCommit(false);
            try {
                for (String sql : script.split(";")) if (!sql.isBlank()) run(c, sql);
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        }
    }
}
