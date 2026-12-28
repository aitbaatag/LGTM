package local.lgtm.backend.execution;

import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/executions")
public class ExecutionController {

    private final ExecutionService service;
    private final Limits limits;

    public ExecutionController(ExecutionService service, Limits limits) {
        this.service = service;
        this.limits = limits;
    }

    @PostMapping
    public ExecutionResponse execute(@RequestBody ExecutionRequest request) {
        if (!ExecutionService.supports(request.language())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported language");
        }
        if (request.source() == null || request.source().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "source must not be empty");
        }
        if (request.source().getBytes(StandardCharsets.UTF_8).length > limits.sourceBytes()) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "source is larger than " + limits.sourceBytes() + " bytes");
        }
        return service.execute(request.language(), request.source());
    }
}
