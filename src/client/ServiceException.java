package client;

/* O servidor recusou o pedido; a mensagem explica porquê. */
public class ServiceException extends Exception {
	public ServiceException(String message) {
		super(message);
	}
}
