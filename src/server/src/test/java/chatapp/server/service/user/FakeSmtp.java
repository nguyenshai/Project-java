package chatapp.server.service.user;

import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** A tiny SMTP server for tests: records every message it accepts. Listens on localhost, port chosen by the system. */
final class FakeSmtp implements AutoCloseable {

    /** One accepted message: the envelope and the raw message data (CRLF lines, dot-unstuffed). */
    record Mail(String from, List<String> to, byte[] data) {
    }

    private final ServerSocket socket;
    private final List<Mail> mails = new CopyOnWriteArrayList<>();
    private final List<Socket> open = new CopyOnWriteArrayList<>();

    FakeSmtp() throws IOException {
        socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread acceptor = new Thread(this::acceptLoop, "fake-smtp");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    int port() {
        return socket.getLocalPort();
    }

    List<Mail> mails() {
        return mails;
    }

    @Override
    public void close() throws IOException {
        socket.close();
        for (Socket s : open) {
            s.close();
        }
    }

    private void acceptLoop() {
        while (!socket.isClosed()) {
            try {
                Socket client = socket.accept();
                open.add(client);
                Thread t = new Thread(() -> serve(client), "fake-smtp-client");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                return;
            }
        }
    }

    private void serve(Socket client) {
        try (client;
             BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));
             OutputStream out = client.getOutputStream()) {
            reply(out, "220 localhost ready");
            String from = null;
            List<String> to = new ArrayList<>();
            String line;
            while ((line = in.readLine()) != null) {
                String upper = line.toUpperCase();
                if (upper.startsWith("EHLO")) {
                    reply(out, "250-localhost", "250 AUTH PLAIN");
                } else if (upper.startsWith("HELO")) {
                    reply(out, "250 localhost");
                } else if (upper.startsWith("AUTH PLAIN")) {
                    if (line.strip().equalsIgnoreCase("AUTH PLAIN")) {
                        reply(out, "334 ");
                        in.readLine();
                    }
                    reply(out, "235 2.7.0 Authentication successful");
                } else if (upper.startsWith("MAIL FROM")) {
                    from = address(line);
                    to = new ArrayList<>();
                    reply(out, "250 OK");
                } else if (upper.startsWith("RCPT TO")) {
                    to.add(address(line));
                    reply(out, "250 OK");
                } else if (upper.startsWith("DATA")) {
                    reply(out, "354 End data with <CR><LF>.<CR><LF>");
                    ByteArrayOutputStream data = new ByteArrayOutputStream();
                    while ((line = in.readLine()) != null && !line.equals(".")) {
                        String text = line.startsWith("..") ? line.substring(1) : line;
                        data.write((text + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
                    }
                    mails.add(new Mail(from, List.copyOf(to), data.toByteArray()));
                    reply(out, "250 OK queued");
                } else if (upper.startsWith("QUIT")) {
                    reply(out, "221 Bye");
                    return;
                } else {
                    reply(out, "250 OK");
                }
            }
        } catch (IOException e) {
            // the client went away or the server was closed
        }
    }

    private static String address(String command) {
        int open = command.indexOf('<'), close = command.indexOf('>');
        return open >= 0 && close > open ? command.substring(open + 1, close) : command;
    }

    private static void reply(OutputStream out, String... lines) throws IOException {
        for (String l : lines) {
            out.write((l + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
        }
        out.flush();
    }
}
