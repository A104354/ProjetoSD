package client;

import common.Graph;
import java.io.*;
import java.util.*;

/* Interface de texto. Cada submit corre numa thread própria, para se continuar a dar comandos. */
public class ClientUI {
	private static final String HELP = """
			Comandos:
			  register <nome> <palavra-passe> <instituição>
			  login <nome> <palavra-passe>            (administrador: login admin <pass>)
			  submit <grafo> <input...>               ex.: submit 1:A;2:B:1;3:C:1;4:A:2,3 ola mundo
			  status
			  addagent <tipo> <endereço> <porto> <capacidade>
			  addrelay <endereço> <porto>
			  rmagent <id>
			  window cliente|instituicao <nome>
			  help | quit
			Grafo: etapas separadas por ';', cada uma 'id:tipo' ou 'id:tipo:dep,dep'.""";

	private static Graph parse(String text) {
		Graph g = new Graph();
		for (String part : text.split(";")) {
			String[] f = part.split(":");
			g.add(f[0], f[1], f.length > 2 ? f[2].split(",") : new String[0]);
		}
		return g;
	}

	public static void main(String[] args) throws IOException {
		String host = args.length > 0 ? args[0] : "localhost";
		int port = args.length > 1 ? Integer.parseInt(args[1]) : 12345;
		BufferedReader stdin = new BufferedReader(new InputStreamReader(System.in));
		try (Client c = new Client(host, port)) {
			System.out.println(HELP);
			int submitted = 0;
			String line;
			while ((line = stdin.readLine()) != null) {
				String[] w = line.trim().split("\\s+");
				try {
					switch (w[0]) {
						case "" -> {
						}
						case "help" -> System.out.println(HELP);
						case "quit" -> {
							return;
						}
						case "register" -> {
							c.register(w[1], w[2], w[3]);
							System.out.println("registado");
						}
						case "login" -> {
							c.login(w[1], w[2]);
							System.out.println("autenticado");
						}
						case "status" -> c.status().forEach(System.out::println);
						case "addagent" -> System.out.println("agente "
								+ c.addAgent(w[1], w[2], Integer.parseInt(w[3]), Integer.parseInt(w[4])));
						case "addrelay" -> System.out.println("agentes " + c.addRelay(w[1], Integer.parseInt(w[2])));
						case "rmagent" -> {
							c.removeAgent(Integer.parseInt(w[1]));
							System.out.println("agente removido");
						}
						case "window" -> {
							if (w[1].equals("cliente"))
								c.newClientWindow(w[2]);
							else
								c.newInstitutionWindow(w[2]);
							System.out.println("nova janela");
						}
						case "submit" -> submit(c, "[" + (++submitted) + "]", parse(w[1]),
								List.of(w).subList(2, w.length));
						default -> System.out.println("comando desconhecido (help)");
					}
				} catch (ServiceException e) {
					System.out.println("erro: " + e.getMessage());
				} catch (InterruptedException e) {
					return;
				} catch (RuntimeException e) {
					System.out.println("comando mal formado (help)");
				}
			}
		}
	}

	private static void submit(Client c, String label, Graph graph, List<String> input) {
		System.out.println(label + " submetida");
		new Thread(() -> {
			try {
				List<String> out = c.submit(graph, input, new TaskListener() {
					public void blocked() {
						System.out.println(label + " bloqueada por falta de tokens");
					}

					public void resumed() {
						System.out.println(label + " retomada");
					}
				});
				System.out.println(label + " resultado: " + out);
			} catch (ServiceException e) {
				System.out.println(label + " erro: " + e.getMessage());
			} catch (IOException | InterruptedException e) {
				System.out.println(label + " ligação perdida");
			}
		}).start();
	}
}
