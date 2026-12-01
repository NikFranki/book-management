package com.example.bookmanagement.borrowing;

import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/borrow-requests")
@Tag(name = "借阅申请")
public class BorrowApplicationController {
    private final BorrowService borrowService;

    public BorrowApplicationController(BorrowService borrowService) {
        this.borrowService = borrowService;
    }

    @GetMapping
    public List<BorrowApplicationResponse> list(Authentication authentication) {
        return borrowService.findApplications(authentication.getName(), isAdmin(authentication));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BorrowApplicationResponse request(@Valid @RequestBody BorrowRequest request, Authentication authentication) {
        return borrowService.requestBorrow(request, authentication.getName());
    }

    @PostMapping("/{id}/approve")
    public BorrowApplicationResponse approve(@PathVariable Long id, Authentication authentication) {
        requireAdmin(authentication);
        return borrowService.approveApplication(id, authentication.getName());
    }

    @PostMapping("/{id}/reject")
    public BorrowApplicationResponse reject(@PathVariable Long id, Authentication authentication) {
        requireAdmin(authentication);
        return borrowService.rejectApplication(id, authentication.getName());
    }

    private boolean isAdmin(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals("ROLE_ADMIN"));
    }

    private void requireAdmin(Authentication authentication) {
        if (!isAdmin(authentication)) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN, "只有管理员可以审批借阅申请");
        }
    }
}
