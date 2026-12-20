package com.frilanceos.backend.finance;

import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.finance.dto.CreateFinanceEntryRequest;
import com.frilanceos.backend.finance.dto.FinanceResponse.FinanceDto;
import com.frilanceos.backend.finance.dto.FinanceResponse.FinanceEntryDto;
import com.frilanceos.backend.finance.dto.FinanceResponse.MySalaryDto;
import com.frilanceos.backend.finance.dto.UpdateFinanceEntryRequest;
import com.frilanceos.backend.finance.dto.UpdatePaymentStatusRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/finance")
public class FinanceController {

    private final FinanceService financeService;

    public FinanceController(FinanceService financeService) {
        this.financeService = financeService;
    }

    /**
     * One month of the register. {@code month} is {@code YYYY-MM}; omitted
     * means the current month. {@code clientId} narrows the whole screen,
     * {@code type} only the operations table — see
     * {@link FinanceService#getFinance}.
     */
    @GetMapping
    public ResponseEntity<FinanceDto> getFinance(@AuthenticationPrincipal SecurityUser currentUser,
                                                  @RequestParam(required = false) UUID clientId,
                                                  @RequestParam(required = false) String month,
                                                  @RequestParam(required = false) FinanceEntryType type) {
        return ResponseEntity.ok(financeService.getFinance(currentUser, clientId, month, type));
    }

    /**
     * «Моя зп». Open to any signed-in member regardless of Finance grant — see
     * {@link FinanceService#getMySalary}. Declared before the {id} routes only
     * for readability; there is no path variable it could collide with.
     */
    @GetMapping("/my-salary")
    public ResponseEntity<MySalaryDto> getMySalary(@AuthenticationPrincipal SecurityUser currentUser,
                                                    @RequestParam(required = false) String month) {
        return ResponseEntity.ok(financeService.getMySalary(currentUser, month));
    }

    @PostMapping("/entries")
    public ResponseEntity<FinanceEntryDto> createEntry(@AuthenticationPrincipal SecurityUser currentUser,
                                                        @Valid @RequestBody CreateFinanceEntryRequest request) {
        return ResponseEntity.ok(financeService.createEntry(currentUser, request));
    }

    @PutMapping("/entries/{id}")
    public ResponseEntity<FinanceEntryDto> updateEntry(@AuthenticationPrincipal SecurityUser currentUser,
                                                        @PathVariable UUID id,
                                                        @Valid @RequestBody UpdateFinanceEntryRequest request) {
        return ResponseEntity.ok(financeService.updateEntry(currentUser, id, request));
    }

    @PatchMapping("/entries/{id}/payment-status")
    public ResponseEntity<FinanceEntryDto> updatePaymentStatus(
            @AuthenticationPrincipal SecurityUser currentUser,
            @PathVariable UUID id,
            @Valid @RequestBody UpdatePaymentStatusRequest request) {
        return ResponseEntity.ok(financeService.updatePaymentStatus(currentUser, id, request));
    }

    /** «Повторити на наступний місяць»: body {@code {"clientId": "...", "month": "YYYY-MM"}}, clientId may be null. */
    @PostMapping("/repeat")
    public ResponseEntity<FinanceService.RepeatMonthResult> repeatMonth(
            @AuthenticationPrincipal SecurityUser currentUser, @RequestBody RepeatMonthRequest request) {
        return ResponseEntity.ok(financeService.repeatMonth(currentUser, request.clientId(), request.month()));
    }

    public record RepeatMonthRequest(UUID clientId, String month) {
    }

    @DeleteMapping("/entries/{id}")
    public ResponseEntity<Void> deleteEntry(@AuthenticationPrincipal SecurityUser currentUser,
                                             @PathVariable UUID id) {
        financeService.deleteEntry(currentUser, id);
        return ResponseEntity.noContent().build();
    }
}
