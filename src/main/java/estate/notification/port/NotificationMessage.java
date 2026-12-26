package estate.notification.port;

public sealed interface NotificationMessage permits TradeAlertMessage, VisitAlertMessage {

    long deliveryId();

    long userId();
}
