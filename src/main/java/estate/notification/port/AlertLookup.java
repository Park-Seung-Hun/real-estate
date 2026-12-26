package estate.notification.port;

import java.util.List;

public interface AlertLookup {

    /** 이 단지를 관심 단지로 둔 가구의 현재 구성원 모두, 사용자 번호 순서. 조건은 걸지 않는다. */
    List<Recipient> recipients(long complexId);

    /** 없으면 예외. */
    TradeDetail trade(long tradeId);

    /** 암호문. */
    byte[] loginEmail(long userId);
}
