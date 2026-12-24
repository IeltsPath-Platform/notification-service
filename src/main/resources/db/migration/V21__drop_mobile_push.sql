-- Mobile push through Firebase is gone, and with it the registered devices, their deliveries and the record of session
-- revocations that existed only to switch devices off. The inbox, WebSocket notices and mail do not use these tables.
DROP TABLE notification_push_deliveries;
DROP TABLE notification_devices;
DROP TABLE processed_session_revocations;
