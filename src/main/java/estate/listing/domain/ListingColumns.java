package estate.listing.domain;

import org.springframework.stereotype.Component;

import estate.common.crypto.ColumnCipher;

/** listing의 암호화 열 dong, ho, address(research R9, 결정 기록 0012). AAD에 행 번호를 넣어 다른 행에 복사한 암호문은 복호화되지 않는다. */
@Component
public class ListingColumns {

    private final ColumnCipher cipher;

    ListingColumns(ColumnCipher cipher) {
        this.cipher = cipher;
    }

    public byte[] encryptDong(long id, String dong) {
        return cipher.encrypt(dong, dongAad(id));
    }

    /** 호가 비었으면 null이다. */
    public byte[] encryptHo(long id, String ho) {
        return ho == null ? null : cipher.encrypt(ho, hoAad(id));
    }

    public byte[] encryptAddress(long id, String address) {
        return cipher.encrypt(address, addressAad(id));
    }

    public String decryptDong(long id, byte[] dong) {
        return cipher.decrypt(dong, dongAad(id));
    }

    public String decryptHo(long id, byte[] ho) {
        return ho == null ? null : cipher.decrypt(ho, hoAad(id));
    }

    public String decryptAddress(long id, byte[] address) {
        return cipher.decrypt(address, addressAad(id));
    }

    private static String dongAad(long id) {
        return "listing.dong:" + id;
    }

    private static String hoAad(long id) {
        return "listing.ho:" + id;
    }

    private static String addressAad(long id) {
        return "listing.address:" + id;
    }
}
