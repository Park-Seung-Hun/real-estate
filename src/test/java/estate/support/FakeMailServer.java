package estate.support;

import jakarta.mail.Header;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 가짜 메일 서버(JVM당 하나). {@code FakeMailServer.willDo("member@example.com", Behavior.REJECT)}처럼 수신자마다 동작을 정한다.
 * 정하지 않은 수신자의 메일은 접수한다. 한 통에 수신자가 여럿이면 접수한 수신자마다 받은 메일 하나로 기록한다.
 * SMTP의 접수 절차만 있고 STARTTLS와 인증은 없다(009 research R11).
 */
public final class FakeMailServer {

    private static final Map<String, Behavior> BEHAVIORS = new ConcurrentHashMap<>();
    private static final List<Mail> RECEIVED = new CopyOnWriteArrayList<>();
    private static final ServerSocket SERVER = start();
    private static final Pattern LISTING_LINK = Pattern.compile("/listings/(\\d+)");

    public enum Behavior {
        /** 본문까지 받고 접수한다. */
        ACCEPT,
        /** 수신자를 그 주소가 든 550으로 거절한다. */
        REJECT,
        /** 수신자를 받으면 응답 없이 연결을 끊는다. */
        DISCONNECT,
        /** 본문까지 받아 기록하고 접수 응답을 보내지 않는다. */
        NO_REPLY
    }

    /**
     * 받은 메일. recipient는 봉투의 수신 주소다. body의 줄바꿈은 {@code \n}이고 끝의 줄바꿈은 뗀다(전송 인코딩에 따라 붙거나 붙지
     * 않기 때문). from은 봉투가 아니라 머리글 From의 주소이고(표시 이름은 뺀다) 머리글이 없으면 null이다.
     */
    public record Mail(String recipient, String subject, String body, List<String> headerNames, String from) {
    }

    private FakeMailServer() {
    }

    private static ServerSocket start() {
        try {
            ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            // 가상 스레드는 데몬이라 응답하지 않고 붙잡은 연결이 있어도 JVM이 끝난다
            Thread.ofVirtual().start(() -> accept(server));
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static int port() {
        return SERVER.getLocalPort();
    }

    /** 이 수신자의 메일에 reset까지 같은 동작을 되풀이한다. */
    public static void willDo(String recipient, Behavior behavior) {
        BEHAVIORS.put(recipient, behavior);
    }

    /** 받은 메일의 복사본(받은 순서). */
    public static List<Mail> received() {
        return List.copyOf(RECEIVED);
    }

    public static List<Mail> receivedBy(String recipient) {
        return RECEIVED.stream().filter(mail -> mail.recipient().equals(recipient)).toList();
    }

    /** 이 수신자가 받은 방문 알림 메일마다 링크가 가리키는 매물 번호(받은 순서). 링크가 없는 방문 알림이 있으면 예외. */
    public static List<Long> visitAlertListings(String recipient) {
        return receivedBy(recipient).stream().filter(mail -> mail.subject().startsWith("[방문 알림]")).map(mail -> {
            Matcher link = LISTING_LINK.matcher(mail.body());
            if (!link.find()) {
                throw new IllegalStateException("방문 알림 메일에 매물 링크가 없다");
            }
            return Long.valueOf(link.group(1));
        }).toList();
    }

    /** 받은 메일과 정한 동작을 비운다. */
    public static void reset() {
        BEHAVIORS.clear();
        RECEIVED.clear();
    }

    private static void accept(ServerSocket server) {
        try {
            while (true) {
                Socket socket = server.accept();
                Thread.ofVirtual().start(() -> serve(socket));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 연결 하나를 처리한다. 수신자의 동작은 RCPT를 받은 때의 값으로 정하고, 접수한 수신자는 다음 MAIL이나 RSET까지 모은다. */
    private static void serve(Socket socket) {
        // 본문의 바이트가 바뀌지 않게 ISO-8859-1로 읽고 해석은 MimeMessage에 맡긴다
        try (socket; BufferedReader in = new BufferedReader(
                new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1))) {
            OutputStream out = socket.getOutputStream();
            reply(out, "220 localhost");
            List<String> recipients = new ArrayList<>();
            boolean noReply = false;
            String line;
            while ((line = in.readLine()) != null) {
                switch (line.split(" ", 2)[0].toUpperCase(Locale.ROOT)) {
                    case "EHLO", "HELO", "NOOP" -> reply(out, "250 OK");
                    case "MAIL", "RSET" -> {
                        recipients.clear();
                        noReply = false;
                        reply(out, "250 OK");
                    }
                    case "RCPT" -> {
                        String recipient = line.substring(line.indexOf('<') + 1, line.indexOf('>'));
                        Behavior behavior = BEHAVIORS.getOrDefault(recipient, Behavior.ACCEPT);
                        if (behavior == Behavior.DISCONNECT) {
                            return;
                        }
                        if (behavior == Behavior.REJECT) {
                            reply(out, "550 <" + recipient + "> rejected");
                        } else {
                            recipients.add(recipient);
                            noReply |= behavior == Behavior.NO_REPLY;
                            reply(out, "250 OK");
                        }
                    }
                    case "DATA" -> {
                        if (recipients.isEmpty()) {
                            reply(out, "503 No valid recipients");
                            continue;
                        }
                        reply(out, "354 Go ahead");
                        RECEIVED.addAll(parse(recipients, readData(in)));
                        if (noReply) {
                            while (in.readLine() != null) {
                                // 클라이언트가 끊을 때까지 응답하지 않는다
                            }
                            return;
                        }
                        reply(out, "250 OK");
                    }
                    case "QUIT" -> {
                        reply(out, "221 Bye");
                        return;
                    }
                    default -> reply(out, "502 Not implemented");
                }
            }
        } catch (IOException ignored) {
            // 클라이언트가 먼저 끊은 경우(읽기 시간 초과, 본문을 쓰다 끊음)
        }
    }

    private static void reply(OutputStream out, String line) throws IOException {
        out.write((line + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    /** 점 하나만 있는 줄까지 읽는다. 점으로 시작하는 줄은 보내는 쪽이 붙인 점 하나를 뗀다. 그 전에 끊기면 던진다. */
    private static byte[] readData(BufferedReader in) throws IOException {
        StringBuilder data = new StringBuilder();
        String line;
        while (!".".equals(line = in.readLine())) {
            if (line == null) {
                throw new EOFException();
            }
            data.append(line.startsWith("..") ? line.substring(1) : line).append("\r\n");
        }
        return data.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    /** 수신자마다 메일 하나. 수신자 말고는 같다. */
    private static List<Mail> parse(List<String> recipients, byte[] data) throws IOException {
        try {
            MimeMessage message = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(data));
            List<String> headerNames = Collections.list(message.getAllHeaders()).stream().map(Header::getName).toList();
            String subject = message.getSubject();
            String body = ((String) message.getContent()).replace("\r\n", "\n").replaceAll("\n+\\z", "");
            // getFrom()은 From이 없으면 Sender를 주므로 머리글을 직접 읽는다
            String fromHeader = message.getHeader("From", null);
            String from = fromHeader == null ? null : new InternetAddress(fromHeader).getAddress();
            return recipients.stream().map(recipient -> new Mail(recipient, subject, body, headerNames, from)).toList();
        } catch (MessagingException e) {
            throw new IllegalStateException(e);
        }
    }
}
