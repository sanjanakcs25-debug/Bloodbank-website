# Blood Bank Management System

Java website + MySQL database. No JavaScript is used.

## 1. How it works

    Browser (HTML + CSS)  <-->  BloodBankServer.java  <-->  Database.java  <--JDBC-->  MySQL

1. You click a button. The HTML form sends the data to Java.
2. BloodBankServer.java checks it.
3. Database.java runs the SQL.
4. Java fills index.html with the latest data and sends the page back.

**Integration is already done.** You only install the tools, create the database and enter your password.

## 2. Files

| File | Purpose |
|---|---|
| index.html | Page layout (frontend) |
| style.css | Design (frontend) |
| BloodBankServer.java | Web server, forms, checks (backend) |
| Database.java | All SQL code (backend) |
| database.sql | Creates tables and sample data |
| db.properties | Your MySQL username and password |
| datasets/donors.csv | Practice dataset (made-up donors) |
| lib/ | Put the MySQL driver here |
| run.bat / run.sh | Starts the project (Windows / Mac, Linux) |

Keep this structure. There is no script.js. The server removes the script tag in index.html automatically.
Do not double-click index.html: it only works through http://localhost:8080.

## 3. Time plan (about 3 hours, an estimate)

| Step | Task | Time |
|---|---|---|
| A | Install JDK, MySQL, Workbench | 45 min |
| B | Create the database | 10 min |
| C | Add driver and password, run | 15 min |
| D | Test every page | 20 min |
| E | Add the dataset | 15 min |
| F | Read the code and practise your demo | 60 min |

## Step A: Install

1. **JDK 17 or newer** (for example from https://adoptium.net). Open a new terminal and check:
   `java -version` and `javac -version`. Both must work.
2. **MySQL Community Server** and **MySQL Workbench**, from https://dev.mysql.com/downloads/
   During server setup, keep port **3306** and **write down the root password**.
3. **MySQL Connector/J** (the Java-to-MySQL driver), from https://dev.mysql.com/downloads/connector/j/
   Choose **Platform Independent**, download the ZIP and extract it.
4. Optional: VS Code with "Extension Pack for Java" to edit the code.

## Step B: Create the database

1. Open MySQL Workbench and click your local connection. Enter the root password.
2. **File > Open SQL Script** and choose `database.sql`.
3. Click the lightning icon to run the whole script.
4. Open a new query tab and run:

       USE bloodbank;
       SHOW TABLES;
       SELECT * FROM donors;

   You should see 5 tables and 3 donors.

**Warning:** running database.sql again deletes everything and starts fresh.

| Table | Stores |
|---|---|
| admins | Login email and phone |
| blood_stock | Units for each of the 8 blood groups |
| donors | Registered donors |
| donations | Donation history (kept even if a donor is deleted) |
| requests | Hospital blood requests |

## Step C: Connect and run

1. Copy the `mysql-connector-j-....jar` file into the `lib` folder.
2. Open `db.properties` in Notepad. Replace `PUT_YOUR_MYSQL_PASSWORD_HERE` with your password. Save.
   Never upload this file to GitHub with your real password in it.
3. Start the project:
   - Windows: double-click `run.bat`
   - Mac / Linux: in a terminal inside the folder, type `sh run.sh`
4. When you see "Blood Bank is running", open **http://localhost:8080**
5. Login: **admin@bloodbank.com** / **9876543210**

Keep the black window open while using the site. Press Ctrl+C to stop.
After changing any .java file, stop and start again. For index.html or style.css, just refresh the browser.

## Step D: Test checklist

Start with fresh sample data.

- [ ] A wrong login shows an error
- [ ] Add a donor, then run `SELECT * FROM donors;` in Workbench. The donor is there
- [ ] Click a donor in the table, change the address, choose Update
- [ ] Delete the donor you added
- [ ] Save a donation. That blood group's stock increases
- [ ] Approve request R001. B+ stock goes down by 2
- [ ] Request 10 units of AB- and approve. It is refused (not enough stock)
- [ ] Download CSV on Donation Records
- [ ] Stop and restart the server. Your data is still there

## Step E: Add datasets

A **dataset** is a collection of records, such as a list of donors. A **database** is where you store them.
Use made-up data. Do not put real people's phone numbers or health details in a college project.

### Method 1: Use the website
Fill in the forms. All rules are checked and stock is updated. Best for a few records.

### Method 2: Write SQL (in Workbench)

    USE bloodbank;
    INSERT INTO donors (id, name, age, gender, phone, address, blood_group, last_donated)
    VALUES ('D201', 'Test Person', 27, 'Female', '9000000099', 'Sagar', 'A+', NULL);

### Method 3: Import a CSV file (best for many records)
1. In Workbench, refresh the Schemas panel and open bloodbank > Tables.
2. Right-click **donors** > **Table Data Import Wizard**.
3. Choose `datasets/donors.csv`.
4. Choose **Use existing table** `bloodbank.donors`. Do not tick the option that empties or drops the table.
5. Check that each CSV column matches the same table column, then finish.
6. Refresh the website.

To make your own: type it in Excel, keep the same column headings, and save as **CSV UTF-8**.

Rules:
- IDs must be new, in the form D + number (D106, D107). A different form such as ABC1 breaks automatic numbering.
- Age 18 to 65. Phone 10 digits.
- gender: Male, Female or Other
- blood_group: A+ A- B+ B- AB+ AB- O+ O-
- Dates: YYYY-MM-DD. Excel may change this, so check the file before importing.
- The website's checks do not run during an import, so check your data first.

**Stock:** importing donors or donations does NOT change blood stock. Only saving a donation on the website does. To set stock yourself:

    UPDATE blood_stock SET units = 20 WHERE blood_group = 'O+';

**Reset demo data** (button on the website) removes your added and imported records. It restores what is written below `-- SAMPLE DATA` in database.sql, including the login. Add INSERT lines there to make your data part of the reset.

## Step F: Understand the code (for your viva)

**BloodBankServer.java**
- `main` starts the server on port 8080
- `handle` reads the address and calls the right method (routing)
- `addDonor`, `addRequest`, `addDonation` check form input
- `appPage` and the `...Page` methods put data into the HTML

**Database.java**
- `connect` opens a JDBC connection using db.properties
- `donors`, `requests`, `stock` use SELECT
- `addDonor`, `updateDonor`, `deleteDonor` use INSERT, UPDATE, DELETE (CRUD)

| Likely question | Short answer |
|---|---|
| How does the frontend work without JavaScript? | HTML forms send GET and POST requests, and Java returns a new page |
| What is JDBC? | The Java standard for talking to databases |
| Why use PreparedStatement with ? | It keeps input separate from SQL, which prevents SQL injection |
| What is a transaction? | Several changes that all succeed or all fail. Used for approval and donation |
| Why use esc()? | It stops typed text from running as HTML (XSS) |
| Do you use Spring Boot? | No. It uses the HTTP server that comes with the JDK |

## Troubleshooting

| Message or problem | Fix |
|---|---|
| 'javac' is not recognized | Install the JDK (not only a JRE), add its bin folder to PATH, open a new terminal |
| No suitable driver | The .jar is not in the lib folder, or you did not start with run.bat / run.sh |
| Access denied for user | Wrong username or password in db.properties |
| Unknown database 'bloodbank' | Run database.sql (Step B) |
| Communications link failure | Start the MySQL service (Windows: open Services, start MySQL) |
| Public Key Retrieval is not allowed | For this local project only, add `?allowPublicKeyRetrieval=true&useSSL=false` to the end of db.url |
| Address already in use | The server is already running. Close the other window |
| run from the folder that has index.html | Keep all files together and use the run script |
| Your college requires JSP/Servlets or Spring Boot | This project uses neither. Confirm this with your guide |

## Limits (good "future scope" points)

- Demo login only: the phone number is stored as plain text. A real system needs hashed passwords.
- It runs on your own computer only. Putting it online needs hosting, HTTPS and stronger security.
- It is built for one admin and small amounts of data.
- Eligibility and compatibility rules are simplified for a student project, not for medical use.
