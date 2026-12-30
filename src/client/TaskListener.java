package client;

/* Avisos sobre uma tarefa submetida, chamados na thread que fez o submit. */
public interface TaskListener {
	void blocked();

	void resumed();
}
