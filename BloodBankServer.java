/* ==========================================================
   Blood Bank Management System - web server (no JavaScript)
   This file: pages, forms and checks.  Database.java: all SQL.
   Start with run.bat (Windows) or run.sh (Mac / Linux),
   then open http://localhost:8080
   Needs JDK 17+, MySQL 8+ and MySQL Connector/J inside lib/
   ========================================================== */

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.*;

public class BloodBankServer {

    static final int PORT = 8080;
    static final int LOW = 8, CRITICAL = 5;                 // stock warning levels (units)
    static final List<String> GROUPS = List.of("A+", "A-", "B+", "B-", "AB+", "AB-", "O+", "O-");
    static final List<String> PAGES = List.of("dashboard", "donors", "availability", "requests", "records");

    // Who can give blood to each group
    static final Map<String, String> CAN_RECEIVE = Map.of(
        "A+", "A+, A-, O+, O-",  "A-", "A-, O-",
        "B+", "B+, B-, O+, O-",  "B-", "B-, O-",
        "AB+", String.join(", ", GROUPS), "AB-", "A-, B-, AB-, O-",
        "O+", "O+, O-",          "O-", "O-");

    /* One logged-in browser. msg/form/confirm are shown once on the next page. */
    static class Session {
        String msg;
        boolean error;
        Map<String, String> form;      // typed values, kept when validation fails
        String formPage;
        String confirmText, confirmAction;
        Map<String, String> confirmData;
    }

    static final Map<String, Session> SESSIONS = new HashMap<>();

    /* ========================================================
       START
       ======================================================== */
    public static void main(String[] args) throws IOException {
        if (!Files.exists(Path.of("index.html")) || !Files.exists(Path.of("style.css"))) {
            System.out.println("ERROR: run this from the folder that has index.html and style.css");
            return;
        }
        try {
            if (Database.stock().size() != GROUPS.size()) {
                System.out.println("ERROR: blood_stock table is incomplete. Run database.sql again.");
                return;
            }
        } catch (SQLException e) {
            System.out.println("ERROR: cannot use the database: " + e.getMessage());
            System.out.println("Check: MySQL is running, database.sql was run, db.properties has your");
            System.out.println("password, and the MySQL Connector/J .jar file is inside the lib folder.");
            return;
        }
        // 127.0.0.1 = only this computer can open the site
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", BloodBankServer::handle);
        server.start();
        System.out.println("Blood Bank is running. Open http://localhost:" + port);
        System.out.println("Press Ctrl+C to stop.");
    }

    /* ========================================================
       ROUTING  (one request at a time, so data stays consistent)
       ======================================================== */
    static synchronized void handle(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            boolean post = ex.getRequestMethod().equals("POST");
            Map<String, String> q = parse(ex.getRequestURI().getRawQuery());
            Map<String, String> f = post
                ? parse(new String(ex.getRequestBody().readNBytes(20_000), StandardCharsets.UTF_8))
                : new HashMap<>();
            String sid = cookie(ex);
            Session s = sid == null ? null : SESSIONS.get(sid);

            if (path.equals("/style.css")) {
                send(ex, 200, "text/css; charset=utf-8", Files.readString(Path.of("style.css")));
                return;
            }
            if (path.equals("/login") && post) { login(ex, f); return; }
            if (path.equals("/login-eye") && post) {          // Show / Hide phone number
                boolean show = !"1".equals(f.get("shown"));
                html(ex, loginPage("", f.getOrDefault("email", ""), f.getOrDefault("phone", ""), show));
                return;
            }
            if (s == null) {
                if (path.equals("/")) html(ex, loginPage("", "", "", false));
                else redirect(ex, "/");
                return;
            }
            if (path.equals("/")) { html(ex, appPage(s, q)); return; }
            if (path.equals("/export.csv")) { exportCsv(ex); return; }

            if (!post) { redirect(ex, "/"); return; }

            switch (path) {
                case "/logout" -> {
                    SESSIONS.remove(sid);
                    ex.getResponseHeaders().add("Set-Cookie", "sid=; Path=/; Max-Age=0");
                    redirect(ex, "/");
                }
                case "/donor/add" -> addDonor(ex, s, f);
                case "/donor/update" -> updateDonor(ex, s, f);
                case "/donor/delete" -> deleteDonor(ex, s, f);
                case "/request/add" -> addRequest(ex, s, f);
                case "/request/decide" -> decide(ex, s, f);
                case "/donation/add" -> addDonation(ex, s, f);
                case "/reset" -> reset(ex, s, f);
                default -> redirect(ex, "/");
            }
        } catch (Exception e) {
            e.printStackTrace();
            send(ex, 500, "text/plain; charset=utf-8", "Something went wrong. Check the Java console.");
        } finally {
            ex.close();
        }
    }

    /* ---------- LOGIN ---------- */
    static void login(HttpExchange ex, Map<String, String> f) throws IOException, SQLException {
        String email = val(f, "email").toLowerCase(), phone = val(f, "phone");
        String error = null;
        if (!email.matches("\\S+@\\S+\\.\\S+")) error = "Enter a valid email address.";
        else if (!phone.matches("\\d{10}")) error = "Phone number must be exactly 10 digits.";
        else if (!Database.validLogin(email, phone)) error = "Email or phone number is incorrect.";

        if (error != null) { html(ex, loginPage(error, email, phone, false)); return; }

        String sid = UUID.randomUUID().toString();
        Session s = new Session();
        s.msg = "Logged in successfully.";
        SESSIONS.put(sid, s);
        ex.getResponseHeaders().add("Set-Cookie", "sid=" + sid + "; Path=/; HttpOnly; SameSite=Strict");
        redirect(ex, "/?page=dashboard");
    }

    /* ---------- DONORS ---------- */
    static Database.Donor donorFromForm(Session s, Map<String, String> f, String id) {
        String name = val(f, "name"), addr = val(f, "addr"), phone = val(f, "phone");
        String gender = val(f, "gender"), group = val(f, "group"), last = val(f, "last");
        int age = number(f, "age");
        String error = null;
        if (name.isEmpty() || addr.isEmpty()) error = "Please fill in the name and address.";
        else if (age < 18 || age > 65) error = "Donor age must be between 18 and 65.";
        else if (!phone.matches("\\d{10}")) error = "Phone number must be exactly 10 digits.";
        else if (!GROUPS.contains(group) || !List.of("Male", "Female", "Other").contains(gender))
            error = "Please choose a gender and blood group.";
        else if (!last.isEmpty() && (date(last) == null || date(last).isAfter(LocalDate.now())))
            error = "Last donated date must be a valid date, not in the future.";
        else if (name.length() > 100 || addr.length() > 200) error = "Name or address is too long.";

        if (error != null) { fail(s, error, f, "donors"); return null; }
        return new Database.Donor(id, name, age, gender, phone, addr, group, last);
    }

    static void addDonor(HttpExchange ex, Session s, Map<String, String> f) throws IOException, SQLException {
        if (!val(f, "sel").isEmpty()) {
            fail(s, "This donor ID already exists. Choose Clear first.", f, "donors");
            redirect(ex, donorUrl(val(f, "sel")));
            return;
        }
        Database.Donor d = donorFromForm(s, f, nextDonorId());
        if (d != null) { Database.addDonor(d); s.msg = "Donor added."; }
        redirect(ex, "/?page=donors");
    }

    static void updateDonor(HttpExchange ex, Session s, Map<String, String> f) throws IOException, SQLException {
        String sel = val(f, "sel");
        if (findDonor(sel) == null) { fail(s, "Click a donor in the table first.", f, "donors"); redirect(ex, "/?page=donors"); return; }
        Database.Donor d = donorFromForm(s, f, sel);
        if (d == null) { redirect(ex, donorUrl(sel)); return; }
        Database.updateDonor(d);
        s.msg = "Donor updated.";
        redirect(ex, "/?page=donors");
    }

    static void deleteDonor(HttpExchange ex, Session s, Map<String, String> f) throws IOException, SQLException {
        String sel = val(f, "sel");
        if (findDonor(sel) == null) { fail(s, "Click a donor in the table first.", f, "donors"); redirect(ex, "/?page=donors"); return; }
        if (!"yes".equals(f.get("confirmed"))) {
            ask(s, "Delete donor " + sel + "? Their donation records are kept.", "/donor/delete", Map.of("sel", sel));
            redirect(ex, donorUrl(sel));
            return;
        }
        Database.deleteDonor(sel);
        s.msg = "Donor deleted.";
        redirect(ex, "/?page=donors");
    }

    /* ---------- BLOOD REQUESTS ---------- */
    static void addRequest(HttpExchange ex, Session s, Map<String, String> f) throws IOException, SQLException {
        String patient = val(f, "patient"), hospital = val(f, "hospital"), group = val(f, "group");
        String contact = val(f, "contact"), urgency = val(f, "urgency");
        int units = number(f, "units");
        String error = null;
        if (patient.isEmpty() || hospital.isEmpty()) error = "Please enter the patient and hospital name.";
        else if (units < 1 || units > 10) error = "Units required must be from 1 to 10.";
        else if (patient.length() > 100 || hospital.length() > 100) error = "Patient or hospital name is too long.";
        else if (!contact.matches("\\d{10}")) error = "Contact number must be exactly 10 digits.";
        else if (!GROUPS.contains(group) || !List.of("Normal", "Urgent", "Emergency").contains(urgency))
            error = "Please choose a blood group and urgency.";

        if (error != null) fail(s, error, f, "requests");
        else {
            Database.addRequest(new Database.Request(nextId("R", Database.requests().stream().map(Database.Request::id).toList()),
                patient, hospital, group, units, contact, urgency, "Pending", LocalDate.now().toString()));
            s.msg = "Request submitted.";
        }
        redirect(ex, "/?page=requests");
    }

    static void decide(HttpExchange ex, Session s, Map<String, String> f) throws IOException, SQLException {
        // button value looks like "approve:R001" or "reject:R001"
        String[] parts = val(f, "decision").split(":", 2);
        for (Database.Request r : Database.requests()) {
            if (parts.length != 2 || !r.id().equals(parts[1]) || !r.status().equals("Pending")) continue;
            if (parts[0].equals("approve")) {
                if (Database.approveRequest(r)) {
                    s.msg = "Approved. " + r.units() + " unit(s) of " + r.group() + " issued.";
                } else {
                    s.msg = "Only " + Database.stock().get(r.group()) + " units of " + r.group()
                        + " in stock. Cannot approve " + r.units() + ".";
                    s.error = true;
                }
            } else if (parts[0].equals("reject")) {
                Database.rejectRequest(r.id());
                s.msg = "Request rejected.";
            }
            break;
        }
        redirect(ex, "/?page=requests");
    }

    /* ---------- DONATIONS ---------- */
    static void addDonation(HttpExchange ex, Session s, Map<String, String> f) throws IOException, SQLException {
        Database.Donor d = findDonor(val(f, "donor"));
        if (d == null) { fail(s, "Register a donor first.", f, "records"); redirect(ex, "/?page=records"); return; }

        String when = val(f, "date").isEmpty() ? LocalDate.now().toString() : val(f, "date");
        int units = val(f, "units").isEmpty() ? 1 : number(f, "units");
        if (date(when) == null || date(when).isAfter(LocalDate.now()) || units < 1 || units > 2) {
            fail(s, "Enter a valid date (not in the future) and 1 or 2 units.", f, "records");
            redirect(ex, "/?page=records");
            return;
        }
        if (date(d.last()) != null && !"yes".equals(f.get("confirmed"))) {
            long gap = Math.abs(ChronoUnit.DAYS.between(date(d.last()), date(when)));
            if (gap < 90) {
                ask(s, "This date is only " + gap + " days from the last donation by " + d.name() + " (90 days recommended). Save anyway?",
                    "/donation/add", Map.of("donor", d.id(), "date", when, "units", String.valueOf(units)));
                s.form = f;
                s.formPage = "records";
                redirect(ex, "/?page=records");
                return;
            }
        }
        Database.addDonation(new Database.Donation(nextId("N", Database.donations().stream().map(Database.Donation::id).toList()),
            d.id(), d.name(), d.group(), when, units));
        s.msg = "Saved. " + units + " unit(s) of " + d.group() + " added to stock.";
        redirect(ex, "/?page=records");
    }

    static void exportCsv(HttpExchange ex) throws IOException, SQLException {
        StringBuilder csv = new StringBuilder("Donation ID,Donor ID,Donor Name,Blood Group,Date,Units");
        for (Database.Donation n : Database.donations()) {
            String name = n.name();
            if (name.matches("^[=+\\-@].*")) name = "'" + name;     // stop spreadsheet formulas
            csv.append('\n').append(String.join(",", n.id(), n.donorId(),
                "\"" + name.replace("\"", "\"\"") + "\"", n.group(), n.date(), String.valueOf(n.units())));
        }
        ex.getResponseHeaders().add("Content-Disposition", "attachment; filename=\"donation-records.csv\"");
        send(ex, 200, "text/csv; charset=utf-8", csv.toString());
    }

    static void reset(HttpExchange ex, Session s, Map<String, String> f) throws IOException, SQLException {
        if ("yes".equals(f.get("confirmed"))) {
            Database.reset();
            s.msg = "Demo data restored.";
        } else {
            ask(s, "Reset everything back to the sample data?", "/reset", Map.of());
        }
        redirect(ex, "/?page=dashboard");
    }

    /* ========================================================
       PAGE BUILDING  (fills your index.html with live data)
       ======================================================== */
    static String template() throws IOException {
        String page = Files.readString(Path.of("index.html"));
        page = page.replaceAll("<script[^>]*src=\"script\\.js\"[^>]*>\\s*</script>", "");
        // toast hides itself after a few seconds, using CSS only
        return page.replace("</head>",
            "<style>#toast.show{animation:hide .3s 3s forwards}"
          + "@keyframes hide{to{opacity:0;visibility:hidden}}"
          + ".rowlink{display:block;color:inherit;text-decoration:none}</style></head>");
    }

    static String loginPage(String error, String email, String phone, boolean show) throws IOException {
        String p = template();
        p = attr(p, "loginForm", "method=\"post\" action=\"/login\"");
        p = attr(p, "l_email", "name=\"email\" value=\"" + esc(email) + "\"");
        p = attr(p, "l_phone", "name=\"phone\" value=\"" + esc(phone) + "\"");
        if (show) {
            p = p.replace("type=\"password\"", "type=\"text\"").replace(">Show</button>", ">Hide</button>");
        }
        p = p.replace("<button type=\"button\" id=\"l_eye\"",
            "<input type=\"hidden\" name=\"shown\" value=\"" + (show ? "1" : "0") + "\">"
          + "<button type=\"submit\" formaction=\"/login-eye\" id=\"l_eye\"");
        // the first submit button is used when Enter is pressed, so add a hidden "Log in" first
        p = p.replaceFirst("(<form[^>]*id=\"loginForm\"[^>]*>)",
            "$1<button type=\"submit\" hidden></button>");
        // Clear = reload an empty login page
        p = p.replace("type=\"button\" id=\"l_clear\"", "type=\"submit\" form=\"clearLogin\" id=\"l_clear\"");
        p = fill(p, "l_err", esc(error));
        return p.replace("</body>", "<form id=\"clearLogin\" action=\"/\"></form></body>");
    }

    static String appPage(Session s, Map<String, String> q) throws IOException, SQLException {
        String page = PAGES.contains(q.get("page")) ? q.get("page") : "dashboard";
        String p = template().replace("<body>", "<body class=\"authed\">");

        // show only the chosen page and highlight its menu button
        p = p.replace("class=\"page active\"", "class=\"page\"")
             .replace("id=\"" + page + "\" class=\"page\"", "id=\"" + page + "\" class=\"page active\"")
             .replace(" class=\"active\"", "");
        for (String name : PAGES) {
            p = p.replace("<button data-page=\"" + name + "\"",
                "<button form=\"navForm\" name=\"page\" value=\"" + name + "\" data-page=\"" + name + "\""
              + (name.equals(page) ? " class=\"active\"" : ""));
            p = p.replace("data-go=\"" + name + "\"",
                "form=\"navForm\" name=\"page\" value=\"" + name + "\"");
        }
        p = button(p, "logoutBtn", "navForm", "/logout");
        p = button(p, "resetBtn", "navForm", "/reset");

        // read the latest data from MySQL once for this page
        Map<String, Integer> stock = Database.stock();
        List<Database.Donor> donors = Database.donors();
        List<Database.Donation> donations = Database.donations();
        List<Database.Request> requests = Database.requests();

        p = dashboard(p, stock, donors, requests);
        p = donorsPage(p, s, q, page, donors, donations);
        p = availability(p, q, stock);
        p = requestsPage(p, s, q, page, requests);
        p = recordsPage(p, s, q, page, donors, donations);

        // confirmation box (replaces the browser's confirm() popup)
        if (s.confirmText != null) {
            StringBuilder box = new StringBuilder("<div class=\"card\" role=\"alert\"><h2>" + esc(s.confirmText)
                + "</h2><form method=\"post\" action=\"" + s.confirmAction + "\" class=\"btns\">"
                + hidden("confirmed", "yes"));
            s.confirmData.forEach((k, v) -> box.append(hidden(k, v)));
            box.append("<button class=\"btn red\">Yes, continue</button>")
               .append("<a class=\"btn\" style=\"text-decoration:none;color:inherit\" href=\"/?page=")
               .append(page).append("\">Cancel</a></form></div>");
            p = p.replace("<main>", "<main>" + box);
        }

        if (s.msg != null) {
            p = attr(p, "toast", "class=\"show" + (s.error ? " err" : "") + "\"");
            p = fill(p, "toast", esc(s.msg));
        }
        s.msg = null; s.error = false; s.form = null; s.formPage = null;
        s.confirmText = null; s.confirmAction = null; s.confirmData = null;

        // empty forms that the buttons / search boxes connect to using form="..."
        return p.replace("</body>",
              "<form id=\"navForm\" method=\"get\" action=\"/\"></form>"
            + "<form id=\"dSearch\" action=\"/\">" + hidden("page", "donors") + "</form>"
            + "<form id=\"aSearch\" action=\"/\">" + hidden("page", "availability") + "</form>"
            + "<form id=\"rFilter\" action=\"/\">" + hidden("page", "requests") + "</form>"
            + "<form id=\"nSearch\" action=\"/\">" + hidden("page", "records") + "</form>"
            + "<form id=\"decideForm\" method=\"post\" action=\"/request/decide\"></form>"
            + "<form id=\"donationForm\" method=\"post\" action=\"/donation/add\"></form></body>");
    }

    static String dashboard(String p, Map<String, Integer> stock, List<Database.Donor> donors, List<Database.Request> requests) {
        long pending = requests.stream().filter(r -> r.status().equals("Pending")).count();
        long lowGroups = GROUPS.stream().filter(g -> stock.get(g) < LOW).count();
        p = fill(p, "stats",
              stat("Total blood units", total(stock), false)
            + stat("Registered donors", donors.size(), false)
            + stat("Pending requests", pending, pending > 0)
            + stat("Groups running low", lowGroups, lowGroups > 0));

        int max = Math.max(20, Collections.max(stock.values()));
        StringBuilder bars = new StringBuilder();
        for (String g : GROUPS) {
            int n = stock.get(g);
            String lv = level(n).equals("ok") ? "" : level(n);
            bars.append("<div class=\"srow\"><span>").append(g).append("</span><div class=\"track\"><div class=\"fill ")
                .append(lv).append("\" style=\"width:").append(n * 100.0 / max).append("%\"></div></div><em>")
                .append(n).append(" u</em></div>");
        }
        p = fill(p, "stockBars", bars.toString());

        StringBuilder latest = new StringBuilder();
        for (int i = requests.size() - 1; i >= 0 && i >= requests.size() - 4; i--) {
            Database.Request r = requests.get(i);
            latest.append("<div class=\"lr\"><div><b>").append(esc(r.patient())).append("</b><br><span>")
                  .append(esc(r.hospital())).append(" &middot; ").append(r.units()).append(" u of ").append(r.group())
                  .append("</span></div>").append(pill(r.status(), r.status())).append("</div>");
        }
        return fill(p, "latestReq", latest.length() > 0 ? latest.toString() : "<p class=\"hint\">No requests yet.</p>");
    }

    static String donorsPage(String p, Session s, Map<String, String> q, String page,
                             List<Database.Donor> donors, List<Database.Donation> donations) {
        String search = val(q, "ds");
        Database.Donor sel = page.equals("donors") ? find(donors, val(q, "sel")) : null;

        // what to show in the form: typed values > selected donor > empty
        Map<String, String> v = new HashMap<>();
        if (sel != null) {
            v.put("name", sel.name()); v.put("age", String.valueOf(sel.age())); v.put("gender", sel.gender());
            v.put("phone", sel.phone()); v.put("addr", sel.addr()); v.put("group", sel.group()); v.put("last", sel.last());
        }
        if ("donors".equals(s.formPage)) v.putAll(s.form);

        p = attr(p, "donorForm", "method=\"post\" action=\"/donor/add\"");
        p = attr(p, "d_id", "value=\"" + (sel != null ? sel.id()
                : nextDonorId(donors, donations)) + "\"");
        for (String key : List.of("name", "age", "phone", "addr", "last")) {
            p = attr(p, "d_" + key, "name=\"" + key + "\" value=\"" + esc(v.getOrDefault(key, "")) + "\"");
        }
        p = p.replace("name=\"d_gender\"", "name=\"gender\"");
        String gender = v.getOrDefault("gender", "Male");
        p = p.replace("value=\"Male\" checked", "value=\"Male\"")
             .replace("value=\"" + esc(gender) + "\">", "value=\"" + esc(gender) + "\" checked>");
        p = attr(p, "d_group", "name=\"group\"");
        p = fill(p, "d_group", options(GROUPS, v.get("group")));
        p = p.replaceFirst("(<form[^>]*id=\"donorForm\"[^>]*>)",
            "$1" + Matcher.quoteReplacement(hidden("sel", sel == null ? "" : sel.id())));

        p = button(p, "d_add", "donorForm", "/donor/add");
        p = button(p, "d_upd", "donorForm", "/donor/update");
        p = button(p, "d_del", "donorForm", "/donor/delete");
        p = button(p, "d_clr", "navForm", null);
        p = p.replace("id=\"d_clr\"", "id=\"d_clr\" name=\"page\" value=\"donors\"");

        p = attr(p, "d_search", "form=\"dSearch\" name=\"ds\" value=\"" + esc(search) + "\" title=\"Press Enter to search\"");

        StringBuilder t = new StringBuilder("<thead><tr><th>ID</th><th>Name</th><th>Age</th><th>Gender</th>"
            + "<th>Phone</th><th>Address</th><th>Group</th><th>Last donated</th></tr></thead><tbody>");
        int shown = 0;
        for (Database.Donor d : donors) {
            if (!(d.id() + d.name() + d.group()).toLowerCase().contains(search.toLowerCase())) continue;
            shown++;
            t.append("<tr class=\"donor-row").append(sel != null && sel.id().equals(d.id()) ? " sel" : "").append("\">");
            for (String cell : new String[]{d.id(), d.name(), String.valueOf(d.age()), d.gender(), d.phone(),
                    d.addr(), d.group(), d.last().isEmpty() ? "-" : d.last()}) {
                t.append("<td><a class=\"rowlink\" href=\"").append(donorUrl(d.id())).append("\">")
                 .append(esc(cell)).append("</a></td>");
            }
            t.append("</tr>");
        }
        if (shown == 0) t.append(emptyRow(8, "No donors found. Fill in the form above and choose Add donor."));
        return fill(p, "donorTable", t.append("</tbody>").toString());
    }

    static String availability(String p, Map<String, String> q, Map<String, Integer> stock) {
        String f = GROUPS.contains(val(q, "bg")) ? val(q, "bg") : "";
        p = attr(p, "a_filter", "form=\"aSearch\" name=\"bg\"");
        p = fill(p, "a_filter", "<option value=\"\">All blood groups</option>" + options(GROUPS, f));
        p = button(p, "a_btn", "aSearch", null);

        StringBuilder t = new StringBuilder(
            "<thead><tr><th>Blood group</th><th>Units available</th><th>Status</th></tr></thead><tbody>");
        StringBuilder c = new StringBuilder("<thead><tr><th>Patient</th><th>Can receive from</th></tr></thead><tbody>");
        for (String g : GROUPS) {
            int n = stock.get(g);
            String label = switch (level(n)) { case "ok" -> "Good"; case "low" -> "Low"; default -> "Critical"; };
            t.append("<tr class=\"").append(f.equals(g) ? "hl" : "").append("\"><td><b>").append(g)
             .append("</b></td><td>").append(n).append("</td><td>").append(pill(level(n), label)).append("</td></tr>");
            c.append("<tr><td><b>").append(g).append("</b></td><td>").append(CAN_RECEIVE.get(g)).append("</td></tr>");
        }
        p = fill(p, "stockTable", t.append("</tbody>").toString());
        p = fill(p, "compat", c.append("</tbody>").toString());
        p = fill(p, "a_total", String.valueOf(total(stock)));
        return fill(p, "a_sub", f.isEmpty() ? "Across all blood groups" : f + ": " + stock.get(f) + " units available");
    }

    static String requestsPage(String p, Session s, Map<String, String> q, String page, List<Database.Request> requests) {
        Map<String, String> v = "requests".equals(s.formPage) ? s.form : Map.of();
        p = attr(p, "reqForm", "method=\"post\" action=\"/request/add\"");
        p = attr(p, "r_id", "value=\"" + nextId("R", requests.stream().map(Database.Request::id).toList()) + "\"");
        p = attr(p, "r_patient", "name=\"patient\" value=\"" + esc(v.getOrDefault("patient", "")) + "\"");
        p = attr(p, "r_hosp", "name=\"hospital\" value=\"" + esc(v.getOrDefault("hospital", "")) + "\"");
        p = attr(p, "r_contact", "name=\"contact\" value=\"" + esc(v.getOrDefault("contact", "")) + "\"");
        p = p.replace("max=\"10\" value=\"1\"", "max=\"10\" value=\"" + esc(v.getOrDefault("units", "1")) + "\"");
        p = attr(p, "r_units", "name=\"units\"");
        p = attr(p, "r_group", "name=\"group\"");
        p = fill(p, "r_group", options(GROUPS, v.get("group")));
        p = attr(p, "r_urg", "name=\"urgency\"");
        p = fill(p, "r_urg", options(List.of("Normal", "Urgent", "Emergency"), v.get("urgency")));
        p = button(p, "r_submit", "reqForm", "/request/add");
        p = button(p, "r_clr", "navForm", null);
        p = p.replace("id=\"r_clr\"", "id=\"r_clr\" name=\"page\" value=\"requests\"");

        String filter = val(q, "status");
        List<String> statuses = List.of("Pending", "Approved", "Rejected");
        if (!statuses.contains(filter)) filter = "";
        p = attr(p, "r_filter", "form=\"rFilter\" name=\"status\"");
        p = fill(p, "r_filter", "<option value=\"\">All statuses</option>" + options(statuses, filter));
        // without JavaScript a dropdown needs a button to apply the filter
        p = p.replaceFirst("(?s)(<select[^>]*id=\"r_filter\".*?</select>)",
            "<div class=\"inline\">$1<button class=\"btn\" form=\"rFilter\">Filter</button></div>");

        StringBuilder t = new StringBuilder("<thead><tr><th>ID</th><th>Patient</th><th>Hospital</th><th>Group</th>"
            + "<th>Units</th><th>Contact</th><th>Urgency</th><th>Date</th><th>Status</th><th>Action</th></tr></thead><tbody>");
        int shown = 0;
        for (int i = requests.size() - 1; i >= 0; i--) {
            Database.Request r = requests.get(i);
            if (!filter.isEmpty() && !r.status().equals(filter)) continue;
            shown++;
            String actions = r.status().equals("Pending")
                ? "<button class=\"btn sm ok\" form=\"decideForm\" name=\"decision\" value=\"approve:" + r.id() + "\">Approve</button> "
                + "<button class=\"btn sm no\" form=\"decideForm\" name=\"decision\" value=\"reject:" + r.id() + "\">Reject</button>"
                : "-";
            t.append("<tr><td>").append(r.id()).append("</td><td>").append(esc(r.patient())).append("</td><td>")
             .append(esc(r.hospital())).append("</td><td><b>").append(r.group()).append("</b></td><td>")
             .append(r.units()).append("</td><td>").append(esc(r.contact())).append("</td><td>")
             .append(pill(esc(r.urgency()), esc(r.urgency()))).append("</td><td>").append(r.date()).append("</td><td>")
             .append(pill(r.status(), r.status())).append("</td><td>").append(actions).append("</td></tr>");
        }
        if (shown == 0) t.append(emptyRow(10, "No requests to show."));
        return fill(p, "reqTable", t.append("</tbody>").toString());
    }

    static String recordsPage(String p, Session s, Map<String, String> q, String page,
                              List<Database.Donor> donors, List<Database.Donation> donations) {
        Map<String, String> v = "records".equals(s.formPage) ? s.form : Map.of();
        StringBuilder opts = new StringBuilder();
        for (Database.Donor d : donors) {
            opts.append("<option value=\"").append(d.id()).append("\"")
                .append(d.id().equals(v.get("donor")) ? " selected" : "").append(">")
                .append(esc(d.id() + " - " + d.name() + " (" + d.group() + ")")).append("</option>");
        }
        if (donors.isEmpty()) opts.append("<option value=\"\">Register a donor first</option>");
        p = attr(p, "n_donor", "form=\"donationForm\" name=\"donor\"");
        p = fill(p, "n_donor", opts.toString());
        p = attr(p, "n_date", "form=\"donationForm\" name=\"date\" value=\""
            + esc(v.getOrDefault("date", LocalDate.now().toString())) + "\"");
        p = p.replace("max=\"2\" value=\"1\"", "max=\"2\" value=\"" + esc(v.getOrDefault("units", "1")) + "\"");
        p = attr(p, "n_units", "form=\"donationForm\" name=\"units\"");
        p = button(p, "n_add", "donationForm", null);

        String search = val(q, "ns");
        p = attr(p, "n_search", "form=\"nSearch\" name=\"ns\" value=\"" + esc(search) + "\" title=\"Press Enter to search\"");
        p = button(p, "n_csv", "navForm", null);
        p = p.replace("id=\"n_csv\"", "id=\"n_csv\" formaction=\"/export.csv\"");

        StringBuilder t = new StringBuilder("<thead><tr><th>Donation ID</th><th>Donor ID</th><th>Donor name</th>"
            + "<th>Blood group</th><th>Donation date</th><th>Units donated</th></tr></thead><tbody>");
        int shown = 0;
        for (int i = donations.size() - 1; i >= 0; i--) {
            Database.Donation n = donations.get(i);
            if (!(n.donorId() + n.name()).toLowerCase().contains(search.toLowerCase())) continue;
            shown++;
            t.append("<tr><td>").append(n.id()).append("</td><td>").append(n.donorId()).append("</td><td>")
             .append(esc(n.name())).append("</td><td><b>").append(n.group()).append("</b></td><td>")
             .append(n.date()).append("</td><td>").append(n.units()).append("</td></tr>");
        }
        if (shown == 0) t.append(emptyRow(6, "No donation records found."));
        return fill(p, "recTable", t.append("</tbody>").toString());
    }

    /* ---------- HTML helpers ---------- */
    /** Adds attributes to the tag that has this id. */
    static String attr(String html, String id, String attributes) {
        return html.replace("id=\"" + id + "\"", "id=\"" + id + "\" " + attributes);
    }

    /** Replaces everything inside the element that has this id (no same-name tags nested inside). */
    static String fill(String html, String id, String content) {
        Matcher m = Pattern.compile("(?s)(<(\\w+)\\b[^<>]*?\\bid=\"" + id + "\"[^<>]*>).*?(</\\2>)").matcher(html);
        // stats / stockBars / latestReq are empty in index.html, so this is safe for them too
        return m.find() ? html.substring(0, m.end(1)) + content + html.substring(m.start(3)) : html;
    }

    /** Connects a button to a form. */
    static String button(String html, String id, String form, String action) {
        return attr(html, id, "type=\"submit\" form=\"" + form + "\" formnovalidate"
            + (action == null ? "" : " formaction=\"" + action + "\" formmethod=\"post\""))
            // remove an older type="button" so the new type is used
            .replace("type=\"button\" id=\"" + id + "\"", "id=\"" + id + "\"");
    }

    static String options(List<String> items, String selected) {
        StringBuilder b = new StringBuilder();
        for (String x : items) b.append("<option").append(x.equals(selected) ? " selected" : "").append(">").append(x).append("</option>");
        return b.toString();
    }

    static String stat(String label, long n, boolean red) {
        return "<div class=\"stat" + (red ? " red" : "") + "\"><span>" + label + "</span><b>" + n + "</b></div>";
    }

    static String pill(String css, String text) { return "<span class=\"pill " + css + "\">" + text + "</span>"; }

    static String emptyRow(int cols, String msg) { return "<tr><td class=\"empty\" colspan=\"" + cols + "\">" + msg + "</td></tr>"; }

    static String hidden(String name, String value) {
        return "<input type=\"hidden\" name=\"" + name + "\" value=\"" + esc(value) + "\">";
    }

    static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    /* ---------- general helpers ---------- */
    static int total(Map<String, Integer> stock) { return stock.values().stream().mapToInt(Integer::intValue).sum(); }

    static String level(int n) { return n < CRITICAL ? "crit" : n < LOW ? "low" : "ok"; }

    static String nextId(String prefix, List<String> ids) {
        int max = 0;
        for (String id : ids) max = Math.max(max, Integer.parseInt(id.substring(1)));
        return prefix + String.format("%03d", max + 1);
    }

    static Database.Donor find(List<Database.Donor> donors, String id) {
        for (Database.Donor d : donors) if (d.id().equals(id)) return d;
        return null;
    }

    static Database.Donor findDonor(String id) throws SQLException { return find(Database.donors(), id); }

    /* Also looks at old donations, so a deleted donor's ID is never given to someone else. */
    static String nextDonorId(List<Database.Donor> donors, List<Database.Donation> donations) {
        List<String> ids = new ArrayList<>();
        donors.forEach(d -> ids.add(d.id()));
        donations.forEach(n -> ids.add(n.donorId()));
        return nextId("D", ids);
    }

    static String nextDonorId() throws SQLException {
        return nextDonorId(Database.donors(), Database.donations());
    }

    static String donorUrl(String id) {
        return "/?page=donors&sel=" + URLEncoder.encode(id, StandardCharsets.UTF_8);
    }

    static String val(Map<String, String> m, String key) { return m.getOrDefault(key, "").trim(); }

    static int number(Map<String, String> m, String key) {
        try { return Integer.parseInt(val(m, key)); } catch (NumberFormatException e) { return 0; }
    }

    static LocalDate date(String s) {
        try { return LocalDate.parse(s); } catch (DateTimeParseException e) { return null; }
    }

    static void fail(Session s, String msg, Map<String, String> form, String page) {
        s.msg = msg; s.error = true; s.form = form; s.formPage = page;
    }

    static void ask(Session s, String text, String action, Map<String, String> data) {
        s.confirmText = text; s.confirmAction = action; s.confirmData = data;
    }

    /* ---------- HTTP helpers ---------- */
    static Map<String, String> parse(String data) {
        Map<String, String> map = new HashMap<>();
        if (data == null || data.isEmpty()) return map;
        for (String pair : data.split("&")) {
            String[] kv = pair.split("=", 2);
            try {
                map.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                        kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
            } catch (IllegalArgumentException ignored) { }
        }
        return map;
    }

    static String cookie(HttpExchange ex) {
        String header = ex.getRequestHeaders().getFirst("Cookie");
        if (header == null) return null;
        for (String c : header.split(";")) if (c.trim().startsWith("sid=")) return c.trim().substring(4);
        return null;
    }

    static void html(HttpExchange ex, String body) throws IOException { send(ex, 200, "text/html; charset=utf-8", body); }

    static void send(HttpExchange ex, int code, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(code, bytes.length);
        ex.getResponseBody().write(bytes);
    }

    static void redirect(HttpExchange ex, String to) throws IOException {
        ex.getResponseHeaders().set("Location", to);
        ex.sendResponseHeaders(303, -1);
    }
}
