package estate.notification.port;

public interface NotificationChannel {

    boolean ready();

    boolean send(NotificationMessage message);
}
