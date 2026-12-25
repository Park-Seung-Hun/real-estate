package estate.common.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 개인정보 열 암호화 단위 테스트(research R10, 결정 기록 0012). 스프링 컨텍스트 없이 돈다.
 *
 * <p>구현이 따라야 할 공개 표면:
 * <ul>
 *   <li>클래스 {@code estate.common.crypto.ColumnCipher}</li>
 *   <li>생성자 {@code ColumnCipher(String keys, String activeVersion)}: {@code keys}는
 *       {@code ESTATE_COLUMN_KEYS} 형식(`버전:base64 32바이트`를 쉼표로 이음), {@code activeVersion}은
 *       {@code ESTATE_COLUMN_KEY_ACTIVE} 값. 키가 없거나, 32바이트가 아니거나, 활성 버전이 목록에 없으면
 *       {@code IllegalArgumentException}을 던진다(앱 시작 실패).</li>
 *   <li>{@code byte[] encrypt(String plaintext, String aad)}: 평문은 UTF-8, 결과는
 *       키 버전(1바이트) + nonce(12바이트) + 암호문 + 태그(16바이트). 새 값은 활성 버전 키로 암호화한다.</li>
 *   <li>{@code String decrypt(byte[] stored, String aad)}: 첫 바이트의 키 버전으로 복호화한다. AAD가 다르거나
 *       값이 변조되면 {@code IllegalStateException}을 던진다.</li>
 *   <li>{@code byte[] encrypt(byte[] plaintext, String aad)}, {@code byte[] decryptBytes(byte[] stored, String aad)}:
 *       평문이 바이트인 것만 다르고 형식과 실패는 위와 같다(008 research R1).</li>
 * </ul>
 */
class ColumnCipherTest {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String EMAIL = "fake-user@example.com";
    private static final String PHOTO_KEY = "1/00000000-0000-4000-8000-0000000000a1";

    private static String randomKey(int bytes) {
        byte[] key = new byte[bytes];
        RANDOM.nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    private static String aad(long userId) {
        return "user.login_email:" + userId;
    }

    @Test
    void decryptReturnsOriginalValue() {
        ColumnCipher cipher = new ColumnCipher("1:" + randomKey(32), "1");

        byte[] stored = cipher.encrypt(EMAIL, aad(1));

        assertThat(cipher.decrypt(stored, aad(1))).isEqualTo(EMAIL);
    }

    @Test
    void resultHoldsKeyVersionNonceCiphertextAndTag() {
        ColumnCipher cipher = new ColumnCipher("1:" + randomKey(32), "1");
        String plaintext = "가짜사용자@example.com";

        byte[] stored = cipher.encrypt(plaintext, aad(1));

        int plaintextBytes = plaintext.getBytes(StandardCharsets.UTF_8).length;
        assertThat(stored).hasSize(1 + 12 + plaintextBytes + 16);
        assertThat(stored[0]).isEqualTo((byte) 1);
    }

    @Test
    void sameValueGetsNewNonceEachTime() {
        ColumnCipher cipher = new ColumnCipher("1:" + randomKey(32), "1");

        byte[] first = cipher.encrypt(EMAIL, aad(1));
        byte[] second = cipher.encrypt(EMAIL, aad(1));

        assertThat(Arrays.copyOfRange(first, 1, 13)).isNotEqualTo(Arrays.copyOfRange(second, 1, 13));
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void decryptFailsWhenAadDiffers() {
        ColumnCipher cipher = new ColumnCipher("1:" + randomKey(32), "1");

        byte[] stored = cipher.encrypt(EMAIL, aad(1));

        assertThatThrownBy(() -> cipher.decrypt(stored, aad(2))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void decryptsOldValueWithPreviousKeyVersion() {
        String key1 = randomKey(32);
        ColumnCipher oldCipher = new ColumnCipher("1:" + key1, "1");
        byte[] old = oldCipher.encrypt(EMAIL, aad(1));

        ColumnCipher rotated = new ColumnCipher("1:" + key1 + ",2:" + randomKey(32), "2");

        assertThat(rotated.decrypt(old, aad(1))).isEqualTo(EMAIL);
        byte[] fresh = rotated.encrypt(EMAIL, aad(1));
        assertThat(fresh[0]).isEqualTo((byte) 2);
        assertThat(rotated.decrypt(fresh, aad(1))).isEqualTo(EMAIL);
    }

    @Test
    void failsToStartWhenKeyIsNot32Bytes() {
        assertThatThrownBy(() -> new ColumnCipher("1:" + randomKey(16), "1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ColumnCipher("1:" + randomKey(33), "1"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void failsToStartWhenKeysAreMissing() {
        assertThatThrownBy(() -> new ColumnCipher(null, "1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ColumnCipher("", "1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void failsToStartWhenActiveVersionIsNotInKeys() {
        assertThatThrownBy(() -> new ColumnCipher("1:" + randomKey(32), "2"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("008/FR-014: 0부터 255까지의 바이트와 빈 바이트가 암호화한 뒤 그대로 복호화된다")
    void decryptBytesReturnsOriginalBytes() {
        ColumnCipher cipher = new ColumnCipher("1:" + randomKey(32), "1");
        byte[] allBytes = new byte[256];
        for (int i = 0; i < allBytes.length; i++) {
            allBytes[i] = (byte) i;
        }

        byte[] stored = cipher.encrypt(allBytes, PHOTO_KEY);
        byte[] storedEmpty = cipher.encrypt(new byte[0], PHOTO_KEY);

        assertThat(stored).hasSize(1 + 12 + allBytes.length + 16);
        assertThat(cipher.decryptBytes(stored, PHOTO_KEY)).isEqualTo(allBytes);
        assertThat(storedEmpty).hasSize(1 + 12 + 16);
        assertThat(cipher.decryptBytes(storedEmpty, PHOTO_KEY)).isEmpty();
    }

    @Test
    @DisplayName("008/FR-014: 다른 사진의 오브젝트 키로는 복호화되지 않는다")
    void decryptBytesFailsWhenAadDiffers() {
        ColumnCipher cipher = new ColumnCipher("1:" + randomKey(32), "1");
        byte[] stored = cipher.encrypt(new byte[] {0, 1, (byte) 255}, PHOTO_KEY);
        assertThat(cipher.decryptBytes(stored, PHOTO_KEY)).containsExactly(0, 1, 255);

        assertThatThrownBy(() -> cipher.decryptBytes(stored, "1/00000000-0000-4000-8000-0000000000a2"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("008/FR-014: 바뀐 암호문은 복호화되지 않는다")
    void decryptBytesFailsWhenTampered() {
        ColumnCipher cipher = new ColumnCipher("1:" + randomKey(32), "1");
        byte[] stored = cipher.encrypt(new byte[] {0, 1, (byte) 255}, PHOTO_KEY);
        assertThat(cipher.decryptBytes(stored, PHOTO_KEY)).containsExactly(0, 1, 255);
        stored[13] ^= 0x01;

        assertThatThrownBy(() -> cipher.decryptBytes(stored, PHOTO_KEY)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("008/FR-014: 바이트 암호화를 추가하기 전에 글자로 암호화해 둔 값이 그대로 복호화된다")
    void decryptsTextStoredBeforeBytesWereSupported() {
        // 바이트 메서드가 없던 때의 encrypt(String, String)이 모두 0인 가짜 키로 만든 값
        byte[] stored = HexFormat.of().parseHex("0103dada89dfc2b1f3e8ceac01e6ba2153b0b023fc08b9d12cbb52425401fba1"
                + "1d69fea1e5af4ce755187db5c4b087ef9a75");
        ColumnCipher cipher = new ColumnCipher("1:" + Base64.getEncoder().encodeToString(new byte[32]), "1");

        assertThat(cipher.decrypt(stored, aad(1))).isEqualTo(EMAIL);
        assertThat(cipher.decryptBytes(stored, aad(1))).isEqualTo(EMAIL.getBytes(StandardCharsets.UTF_8));
    }
}
