package estate.notification.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AlertLookup {

    /** 이 단지를 관심 단지로 둔 가구의 현재 구성원 모두, 사용자 번호 순서. 조건은 걸지 않는다. */
    List<Recipient> recipients(long complexId);

    /** 없으면 예외. */
    TradeDetail trade(long tradeId);

    /** 암호문. 사용자가 없거나 로그인 이메일이 검증되지 않았으면 예외. */
    byte[] loginEmail(long userId);

    /** 방문 일시가 after보다 뒤이고 until 이하. 방문 일시, 매물 번호, 사용자 번호 순서. */
    List<VisitTarget> visitTargets(Instant after, Instant until);

    /** 현재 구성원이고 관심 단지일 때만. */
    Optional<VisitDetail> visit(long listingId, long userId);
}
