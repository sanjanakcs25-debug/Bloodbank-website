-- Blood Bank Management System - MySQL database
-- WARNING: running this whole file again DELETES your data and starts fresh.

CREATE DATABASE IF NOT EXISTS bloodbank;
USE bloodbank;

DROP TABLE IF EXISTS donations;
DROP TABLE IF EXISTS requests;
DROP TABLE IF EXISTS donors;
DROP TABLE IF EXISTS blood_stock;
DROP TABLE IF EXISTS admins;

-- Login accounts (the phone number is the password, demo only)
CREATE TABLE admins (
  email VARCHAR(100) PRIMARY KEY,
  phone CHAR(10) NOT NULL
);

CREATE TABLE blood_stock (
  blood_group VARCHAR(3) PRIMARY KEY,
  units INT NOT NULL CHECK (units >= 0)
);

CREATE TABLE donors (
  id VARCHAR(10) PRIMARY KEY,
  name VARCHAR(100) NOT NULL,
  age INT NOT NULL CHECK (age BETWEEN 18 AND 65),
  gender VARCHAR(10) NOT NULL,
  phone CHAR(10) NOT NULL,
  address VARCHAR(200) NOT NULL,
  blood_group VARCHAR(3) NOT NULL,
  last_donated DATE NULL,
  FOREIGN KEY (blood_group) REFERENCES blood_stock(blood_group)
);

-- No foreign key to donors: history must stay even if a donor is deleted
CREATE TABLE donations (
  id VARCHAR(10) PRIMARY KEY,
  donor_id VARCHAR(10) NOT NULL,
  donor_name VARCHAR(100) NOT NULL,
  blood_group VARCHAR(3) NOT NULL,
  donation_date DATE NOT NULL,
  units INT NOT NULL CHECK (units BETWEEN 1 AND 2),
  FOREIGN KEY (blood_group) REFERENCES blood_stock(blood_group)
);

CREATE TABLE requests (
  id VARCHAR(10) PRIMARY KEY,
  patient VARCHAR(100) NOT NULL,
  hospital VARCHAR(100) NOT NULL,
  blood_group VARCHAR(3) NOT NULL,
  units INT NOT NULL CHECK (units BETWEEN 1 AND 10),
  contact CHAR(10) NOT NULL,
  urgency VARCHAR(10) NOT NULL,
  status VARCHAR(10) NOT NULL DEFAULT 'Pending',
  request_date DATE NOT NULL,
  FOREIGN KEY (blood_group) REFERENCES blood_stock(blood_group)
);

-- SAMPLE DATA
-- The "Reset demo data" button runs everything below this line.
-- Do not use a semicolon inside any text value below.
DELETE FROM donations;
DELETE FROM requests;
DELETE FROM donors;
DELETE FROM blood_stock;
DELETE FROM admins;

INSERT INTO admins (email, phone) VALUES ('admin@bloodbank.com', '9876543210');

INSERT INTO blood_stock (blood_group, units) VALUES
  ('A+', 15), ('A-', 7), ('B+', 10), ('B-', 5), ('AB+', 6), ('AB-', 3), ('O+', 14), ('O-', 6);

INSERT INTO donors (id, name, age, gender, phone, address, blood_group, last_donated) VALUES
  ('D001', 'Sanjana Mahale', 20, 'Female', '9876543210', 'Kargal', 'A+', '2026-11-20'),
  ('D002', 'Riya Sharma', 24, 'Female', '9812345678', 'Jayanagar', 'B+', '2026-10-15'),
  ('D003', 'Neha Patil', 22, 'Female', '9900112233', 'Basavanagudi', 'O+', '2026-09-10');

INSERT INTO donations (id, donor_id, donor_name, blood_group, donation_date, units) VALUES
  ('N001', 'D001', 'Sanjana Mahale', 'A+', '2026-11-20', 1),
  ('N002', 'D002', 'Riya Sharma', 'B+', '2026-10-15', 1),
  ('N003', 'D003', 'Neha Patil', 'O+', '2026-09-10', 1);

INSERT INTO requests (id, patient, hospital, blood_group, units, contact, urgency, status, request_date) VALUES
  ('R001', 'Rohit Kumar', 'City Hospital', 'B+', 2, '9876543210', 'Urgent', 'Pending', '2026-11-25');
