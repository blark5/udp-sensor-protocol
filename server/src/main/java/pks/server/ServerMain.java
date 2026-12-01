package pks.server;

import java.util.Scanner;

public final class ServerMain {
    public static void main(String[] args) {
        if (args.length > 0) {
            System.err.println("Usage: java -jar server.jar");
            return;
        }
        try (Scanner input = new Scanner(System.in)) {
            ServerConsole console = new ServerConsole(input);
            try (ServerController server = new ServerController(console, ServerConfig.DEFAULT)) {
                if (server.startInteractive()) console.run(server);
            }
        }
    }
}
