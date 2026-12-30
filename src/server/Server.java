package server;

import java.io.IOException;
import java.net.*;

public class Server {
	public static void main(String[] args) throws IOException {
		if (args.length != 5) {
			System.err.println("Uso: server.Server <porto> <T> <Lc> <Li> <password-admin>");
			return;
		}
		GestorTokens accounts = new GestorTokens(Integer.parseInt(args[1]), Integer.parseInt(args[2]),
				Integer.parseInt(args[3]));
		AgentManager agents = new AgentManager();

		try (ServerSocket ss = new ServerSocket(Integer.parseInt(args[0]))) {
			while (true) {
				Socket s = ss.accept();
				try {
					new Thread(new Session(s, accounts, agents, args[4])).start();
				} catch (IOException e) {
					s.close();
				}
			}
		}
	}
}
