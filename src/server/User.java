package server;

/* Utilizador. O campo used é protegido pelo lock da sua instituição. */
class User {
	final String name, password;
	final Institution inst;
	int used = 0;

	User(String name, String password, Institution inst) {
		this.name = name;
		this.password = password;
		this.inst = inst;
	}
}
