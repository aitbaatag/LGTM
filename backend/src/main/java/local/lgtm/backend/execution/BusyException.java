package local.lgtm.backend.execution;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** All run slots are taken: the client should retry shortly. */
public class BusyException extends ResponseStatusException {
    public BusyException() {
        super(HttpStatus.TOO_MANY_REQUESTS, "all run slots are busy, try again in a moment");
    }
}
