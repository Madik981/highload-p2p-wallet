package kz.highload.api.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import kz.highload.api.dto.Credentials;
import kz.highload.api.dto.Profile;
import kz.highload.api.service.AuthService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {
    private final AuthService auth;

    @PostMapping(value = "/register", consumes = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public Profile register(@Valid @RequestBody Credentials input, HttpServletRequest request) {
        return start(auth.register(input), request);
    }

    @PostMapping(value = "/login", consumes = "application/json")
    public Profile login(@Valid @RequestBody Credentials input, HttpServletRequest request) {
        return start(auth.login(input), request);
    }

    private Profile start(Profile profile, HttpServletRequest request) {
        var previous = request.getSession(false);
        if (previous != null) previous.invalidate();
        request.getSession(true).setAttribute(Profile.SESSION_KEY, profile);
        return profile;
    }

    @GetMapping("/me")
    public Profile me(@SessionAttribute(value = Profile.SESSION_KEY, required = false) Profile profile) {
        if (profile == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Login required");
        return profile;
    }

    @PostMapping(value = "/logout", consumes = "application/json")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) session.invalidate();
    }
}
