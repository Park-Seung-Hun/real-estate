package estate.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 가구 테스트 도우미: {@code new Households(mockMvc, jdbc, sessions)}. 가구 만들기, 초대 발급, 수락은 계약의 API로 하고(T021, T042 뒤에 동작),
 * API로 만들 수 없는 상태(구성원이 둘이면서 수락 대기 중인 초대, 정해진 status, created_at, expires_at의 초대)만 {@code insertInvitation}으로 SQL에 넣는다.
 * 구성원이 둘이면서 수락 대기 중인 초대가 있는 상태: {@code world()} 뒤에 {@code insertInvitation(world.householdA(), world.ownerA().userId(), "대기", ...)}.
 */
public final class Households {

    /** 로그인한 가짜 계정. */
    public record Person(Cookie cookie, long userId) {
    }

    /** 가구 A(ownerA, memberA), 가구 B(ownerB), 가구 없는 사람(loner). */
    public record World(long householdA, long householdB, Person ownerA, Person memberA, Person ownerB, Person loner) {
    }

    /** SQL로 넣은 초대. token은 원문이고 DB에는 SHA-256만 있다. */
    public record InsertedInvitation(long id, String token) {
    }

    private static final String ORIGIN = "https://localhost";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();

    private final MockMvc mockMvc;
    private final JdbcClient jdbc;
    private final SessionRows sessions;
    private final LoginClient login;

    public Households(MockMvc mockMvc, JdbcClient jdbc, SessionRows sessions) {
        this.mockMvc = mockMvc;
        this.jdbc = jdbc;
        this.sessions = sessions;
        this.login = new LoginClient(mockMvc);
    }

    /** 새 sub의 가짜 계정으로 로그인한다. 초대 발급은 재인증 대상이라 로그인 직후(5분 안)에 호출한다. */
    public Person newPerson() throws Exception {
        String id = UUID.randomUUID().toString();
        return newPerson(GoogleAccount.of("household-" + id, "household-" + id + "@example.com"));
    }

    /** 이 계정으로 로그인한 사람. */
    public Person newPerson(GoogleAccount account) throws Exception {
        Cookie cookie = login.login(account).requireSessionCookie();
        return new Person(cookie, Long.parseLong(sessions.rowOf(SessionRows.idOfCookie(cookie.getValue())).principalName()));
    }

    /** POST /api/v1/household(201). 만든 가구 번호를 준다. */
    public long createHousehold(Person owner) throws Exception {
        mockMvc.perform(write(post("/api/v1/household"), owner)).andExpect(status().isCreated());
        return householdIdOf(owner);
    }

    /** POST /api/v1/household/invitations(201). 응답의 token(링크의 # 뒤 값)을 준다. */
    public String invite(Person owner, int expiresInDays) throws Exception {
        String body = mockMvc.perform(write(post("/api/v1/household/invitations"), owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expiresInDays\": " + expiresInDays + "}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode token = JSON.readTree(body).path("token");
        assertThat(token.isString()).as("초대 발급 응답의 token").isTrue();
        return token.asString();
    }

    /** POST /api/v1/invitations/accept(204). */
    public void accept(Person person, String token) throws Exception {
        mockMvc.perform(write(post("/api/v1/invitations/accept"), person)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"token\": \"" + token + "\"}"))
                .andExpect(status().isNoContent());
    }

    /** owner가 3일짜리 초대를 발급하고 새 사람이 수락해 member가 된다. */
    public Person addMember(Person owner) throws Exception {
        Person member = newPerson();
        accept(member, invite(owner, 3));
        return member;
    }

    /** 가구 둘과 사용자 넷: 가구 A의 owner와 member, 가구 B의 owner, 가구 없는 사람. */
    public World world() throws Exception {
        Person ownerA = newPerson();
        long householdA = createHousehold(ownerA);
        Person memberA = addMember(ownerA);
        Person ownerB = newPerson();
        long householdB = createHousehold(ownerB);
        return new World(householdA, householdB, ownerA, memberA, ownerB, newPerson());
    }

    /** 초대 한 건을 SQL로 넣는다(번호는 시퀀스). 토큰 원문은 43자 base64url이고 token_hash에는 그 ASCII 바이트의 SHA-256 32바이트를 넣는다. */
    public InsertedInvitation insertInvitation(long householdId, long createdBy, String status, Instant createdAt, Instant expiresAt) {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        long id = jdbc.sql("select nextval('invitation_id_seq')").query(Long.class).single();
        jdbc.sql("""
                insert into invitation (id, household_id, created_by, token_hash, status, expires_at, created_at)
                values (:id, :household, :creator, :hash, :status, :expires, :created)""")
                .param("id", id).param("household", householdId).param("creator", createdBy).param("hash", sha256(token))
                .param("status", status).param("expires", Timestamp.from(expiresAt)).param("created", Timestamp.from(createdAt))
                .update();
        return new InsertedInvitation(id, token);
    }

    /** 이 사용자의 가구 번호. 가구가 없으면 예외. */
    public long householdIdOf(Person person) {
        return jdbc.sql("select household_id from household_member where user_id = :u").param("u", person.userId())
                .query(Long.class).single();
    }

    /** 알림 설정 행. tradeAlertOnAt이 null이면 거래 알림이 꺼진 것이다. */
    public record AlertSetting(Instant tradeAlertOnAt, boolean visitAlertOn, int visitAlertLeadHours) {

        /** 방문 알림이 처음 값(켜짐, 하루 전)인 설정. */
        public AlertSetting(Instant tradeAlertOnAt) {
            this(tradeAlertOnAt, true, 24);
        }
    }

    /** 이 사용자의 알림 설정 행. 행이 없으면 빈 값. */
    public Optional<AlertSetting> alertSetting(long userId) {
        return jdbc.sql("select trade_alert_on_at, visit_alert_on, visit_alert_lead_hours from notification_setting where user_id = :u")
                .param("u", userId)
                .query((rs, n) -> {
                    Timestamp at = rs.getTimestamp("trade_alert_on_at");
                    return new AlertSetting(at == null ? null : at.toInstant(), rs.getBoolean("visit_alert_on"),
                            rs.getInt("visit_alert_lead_hours"));
                }).optional();
    }

    /** 이 사람의 거래 알림을 켠 시각을 SQL로 바꾼다. null이면 꺼짐. 바뀐 행이 하나가 아니면 예외. */
    public void tradeAlertOnAt(Person person, Instant at) {
        requireOne(jdbc.sql("update notification_setting set trade_alert_on_at = :at where user_id = :u")
                .param("at", Complexes.timestamp(at)).param("u", person.userId()).update());
    }

    /** 이 사람의 방문 알림 켜짐 여부와 시점을 SQL로 바꾼다. 바뀐 행이 하나가 아니면 예외. */
    public void visitAlert(Person person, boolean on, int leadHours) {
        requireOne(jdbc.sql("update notification_setting set visit_alert_on = :on, visit_alert_lead_hours = :lead where user_id = :u")
                .param("on", on).param("lead", leadHours).param("u", person.userId()).update());
    }

    /** 이 사용자의 알림 설정 행을 SQL로 삭제한다. 삭제한 행이 하나가 아니면 예외. */
    public void deleteAlertSetting(long userId) {
        requireOne(jdbc.sql("delete from notification_setting where user_id = :u").param("u", userId).update());
    }

    /** 이 사람이 가구에 들어온 시각을 SQL로 바꾼다. 바뀐 행이 하나가 아니면 예외. */
    public void joinedAt(Person person, Instant at) {
        requireOne(jdbc.sql("update household_member set joined_at = :at where user_id = :u")
                .param("at", Complexes.timestamp(at)).param("u", person.userId()).update());
    }

    /** 이 시각부터 가구에 있고 거래 알림을 켠 사람으로 바꾼다. */
    public void receivesSince(Person person, Instant at) {
        joinedAt(person, at);
        tradeAlertOnAt(person, at);
    }

    /** HTTPS 요청에 이 사람의 세션 쿠키를 붙인다. */
    public static MockHttpServletRequestBuilder secure(MockHttpServletRequestBuilder builder, Person person) {
        return Https.https(builder).cookie(person.cookie());
    }

    /** 상태를 바꾸는 요청: {@link #secure}에 Origin을 더한다. */
    public static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder builder, Person person) {
        return secure(builder, person).header(HttpHeaders.ORIGIN, ORIGIN);
    }

    static void requireOne(int updated) {
        if (updated != 1) {
            throw new IllegalStateException("바뀐 행이 하나가 아니다: " + updated);
        }
    }

    private static byte[] sha256(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
