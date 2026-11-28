package com.networksproj.server.controller;

import com.networksproj.server.model.User;
import com.networksproj.server.repository.UserRepository;
import com.networksproj.server.security.CurrentUser;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.List;

@RestController
@RequestMapping("/api")
public class UserController {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final UserRepository users;

    public UserController(UserRepository users) {
        this.users = users;
    }

    /**
     * Usernames containing "search", never including me, in alphabetical order.
     *   limit = page size (1 to 100, default 20)
     *   page  = which page, starting at 0
     * The header X-Total-Count says how many users match in total, so a client knows
     * whether there are more pages.
     */
    @GetMapping("/users")
    public ResponseEntity<List<String>> search(Principal principal,
                                               @RequestParam(defaultValue = "") String search,
                                               @RequestParam(defaultValue = "" + DEFAULT_LIMIT) int limit,
                                               @RequestParam(defaultValue = "0") int page) {
        String me = CurrentUser.resolve(principal, null);

        int size = Math.min(Math.max(limit, 1), MAX_LIMIT);
        PageRequest request = PageRequest.of(Math.max(page, 0), size,
                Sort.by(Sort.Order.asc("username").ignoreCase()));

        Page<User> result = users.findByUsernameContainingIgnoreCaseAndUsernameNot(search.trim(), me, request);

        List<String> names = result.getContent().stream().map(User::getUsername).toList();
        return ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(result.getTotalElements()))
                .body(names);
    }
}