package estate.listing.domain;

import org.springframework.data.jpa.repository.JpaRepository;

// 관심 단지 추가에 save를 쓰지 않는다. 키를 직접 정하는 엔티티라 save는 merge가 되어 이미 있는 added_at을 덮어쓴다.
// 추가는 insert on conflict do nothing으로 한다(research R6)
public interface InterestComplexRepository extends JpaRepository<InterestComplex, InterestComplex.Key> {
}
