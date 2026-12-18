RushDL ChatApp - release (Java 21 or newer, PostgreSQL 17)

1. Create the database
   Run script/create_database.sql on an empty PostgreSQL database.
   Optional sample data: script/sample_data.sql (sign-in password for the sample accounts: chatapp123).

2. Edit chatapp.properties (this folder)
   - db.url, db.user, db.password : your PostgreSQL connection
   - server.host, server.port     : where the clients find the server
   - mail.* and llm.*             : optional (password reset email, AI chat help)
   Nothing else needs changing.

3. Start, in this order, from THIS folder (the config is read from the working directory)
   java "-Dchatapp.config=../chatapp.properties" -jar server.jar
   java -jar server.jar
   java -jar admin.jar      (admin app)
   java -jar user.jar       (user app, start as many as you like)

Sample sign-ins: admin / mayachen (user), both with password chatapp123.
