package server;

import common.TaggedConnection;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;

/** Servidor de coordenação: aceita conexões e cria uma sessão por cliente. */
public class Server {
    private final ServerSocket serverSocket;
    private final Coordinator coordinator;

    public Server(int port, String adminPassword, int stepCost, int clientLimit, int institutionLimit)
            throws IOException {
        this.serverSocket = new ServerSocket(port);
        this.coordinator = new Coordinator(new Users(adminPassword, stepCost, clientLimit, institutionLimit));
    }

    public void run() throws IOException {
        while (true) {
            Socket socket = serverSocket.accept();
            new Session(new TaggedConnection(socket), coordinator).start();
        }
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 12345;
        String adminPassword = args.length > 1 ? args[1] : "admin";
        int stepCost = args.length > 2 ? Integer.parseInt(args[2]) : 1;
        int clientLimit = args.length > 3 ? Integer.parseInt(args[3]) : 20;
        int institutionLimit = args.length > 4 ? Integer.parseInt(args[4]) : 50;
        System.out.println("Servidor no porto " + port + " (T=" + stepCost + ", LC=" + clientLimit
                + ", LI=" + institutionLimit + ")");
        new Server(port, adminPassword, stepCost, clientLimit, institutionLimit).run();
    }
}
