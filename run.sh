#!/bin/sh
cd "$(dirname "$0")" || exit 1
javac -encoding UTF-8 -d out BloodBankServer.java Database.java || exit 1
java -cp "out:lib/*" BloodBankServer
