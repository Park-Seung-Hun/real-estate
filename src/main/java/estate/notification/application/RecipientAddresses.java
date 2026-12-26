package estate.notification.application;

import org.springframework.stereotype.Service;

import estate.common.crypto.ColumnCipher;
import estate.notification.port.AlertLookup;

@Service
public class RecipientAddresses {

    private final AlertLookup lookup;
    private final ColumnCipher cipher;

    public RecipientAddresses(AlertLookup lookup, ColumnCipher cipher) {
        this.lookup = lookup;
        this.cipher = cipher;
    }

    public String emailOf(long userId) {
        // AAD는 로그인이 저장할 때 사용한 글자와 같아야 한다(결정 기록 0012)
        return cipher.decrypt(lookup.loginEmail(userId), "user.login_email:" + userId);
    }
}
