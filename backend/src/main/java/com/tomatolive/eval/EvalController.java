package com.tomatolive.eval;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/eval")
public class EvalController {

    private final EvalService evalService;

    public EvalController(EvalService evalService) {
        this.evalService = evalService;
    }

    @PostMapping("/actors")
    public ResponseEntity<EvalService.EvalActorsResponse> createActors(
            @RequestBody EvalService.EvalActorsRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(evalService.provisionActors(req));
    }
}
