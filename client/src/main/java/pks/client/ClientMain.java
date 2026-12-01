package pks.client;

import java.util.Scanner;

public final class ClientMain {
    private ClientMain() {}

    public static void main(String[] args) {
        if (args.length > 0) {
            System.err.println("Usage: java -jar tester.jar");
            return;
        }
        try (Scanner input = new Scanner(System.in);
             ClientTester tester = new ClientTester()) {
            new ClientConsole(input).run(tester);
        }
    }
}
