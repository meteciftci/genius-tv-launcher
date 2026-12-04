package dev.evim.tv.data;

import dadb.AdbConnection;
import dadb.AdbException;
import dadb.AdbKeyPair;
import dadb.AdbStream;
import java.net.Socket;

// Dadb 2.0.0'ın JVM katmanı, zaman aşımını değiştirebildiğimiz bir soket kullanmamızı sağlar.
// AdbConnection Kotlin'de internal; Java'dan erişildiği için dadb sürümü yükseltilirken bu sınıf yeniden denetlenmeli.
final class AdbSocketTransport {
    private final AdbConnection connection;

    AdbSocketTransport(Socket socket, AdbKeyPair keys) {
        connection = AdbConnection.Companion.connect(socket, keys, 10_000);
    }

    boolean supportsFeature(String feature) {
        return connection.supportsFeature(feature);
    }

    AdbStream open(String destination) throws AdbException {
        return connection.open(destination);
    }

    void close() {
        connection.close();
    }
}
