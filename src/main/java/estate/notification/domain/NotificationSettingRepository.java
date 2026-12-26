package estate.notification.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NotificationSettingRepository extends JpaRepository<NotificationSetting, Long> {

    /** 행이 없어도 예외가 아니고, 호출한 자리에서 바로 데이터베이스에 나간다. */
    @Modifying
    @Query("delete from NotificationSetting s where s.userId = :userId")
    int deleteByUser(@Param("userId") long userId);
}
