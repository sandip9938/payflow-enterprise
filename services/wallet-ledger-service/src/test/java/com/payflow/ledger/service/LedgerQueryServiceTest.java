package com.payflow.ledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.payflow.account.domain.Account;
import com.payflow.account.security.RoleName;
import com.payflow.account.service.AccountService;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.web.PagedResponse;
import com.payflow.ledger.api.LedgerStatementEntryResponse;
import com.payflow.ledger.domain.JournalTxType;
import com.payflow.ledger.domain.LedgerDirection;
import com.payflow.ledger.repository.LedgerEntryRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class LedgerQueryServiceTest {

    @Mock
    private AccountService accountService;

    @Mock
    private LedgerEntryRepository ledgerEntryRepository;

    private LedgerQueryService queryService;

    @BeforeEach
    void setUp() {
        queryService = new LedgerQueryService(accountService, ledgerEntryRepository);
    }

    @Test
    void capsSizeAt100AndUsesDefaultBoundsWithoutDirectionFilter() {
        UUID accountId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        Set<RoleName> roles = Set.of(RoleName.ROLE_USER);
        LedgerStatementEntryResponse row = new LedgerStatementEntryResponse(
                UUID.randomUUID(), UUID.randomUUID(), "DEP-1", JournalTxType.DEPOSIT, "INR",
                LedgerDirection.CREDIT, new BigDecimal("100.0000"), new BigDecimal("100.0000"),
                "Top up", Instant.parse("2027-01-02T08:00:00Z"));

        when(accountService.getAccountForCaller(accountId, ownerId, roles))
                .thenReturn(Account.createPersonal("PFW-P-0001", ownerId, "INR"));
        when(ledgerEntryRepository.findStatementEntries(
                eq(accountId), eq(LedgerQueryService.MIN_BOUND), eq(LedgerQueryService.MAX_BOUND), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(row), PageRequest.of(0, 100), 1));

        PagedResponse<LedgerStatementEntryResponse> response =
                queryService.getAccountStatement(accountId, ownerId, roles, null, null, null, 0, 500);

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(ledgerEntryRepository).findStatementEntries(
                eq(accountId), eq(LedgerQueryService.MIN_BOUND), eq(LedgerQueryService.MAX_BOUND), pageableCaptor.capture());
        assertThat(pageableCaptor.getValue().getPageSize()).isEqualTo(LedgerQueryService.MAX_PAGE_SIZE);
        assertThat(response.size()).isEqualTo(100);
        assertThat(response.content()).containsExactly(row);
    }

    @Test
    void routesDirectionFilteredQueriesToDirectionRepositoryMethod() {
        UUID accountId = UUID.randomUUID();
        UUID auditorId = UUID.randomUUID();
        Set<RoleName> roles = Set.of(RoleName.ROLE_AUDITOR);
        Instant from = Instant.parse("2027-01-01T00:00:00Z");
        Instant to = Instant.parse("2027-01-02T23:59:59Z");

        when(accountService.getAccountForCaller(accountId, auditorId, roles))
                .thenReturn(Account.createPersonal("PFW-P-0002", UUID.randomUUID(), "INR"));
        when(ledgerEntryRepository.findStatementEntriesByDirection(
                eq(accountId), eq(from), eq(to), eq(LedgerDirection.DEBIT), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(1, 10), 0));

        PagedResponse<LedgerStatementEntryResponse> response = queryService.getAccountStatement(
                accountId, auditorId, roles, from, to, LedgerDirection.DEBIT, 1, 10);

        verify(ledgerEntryRepository).findStatementEntriesByDirection(
                eq(accountId), eq(from), eq(to), eq(LedgerDirection.DEBIT), eq(PageRequest.of(1, 10)));
        assertThat(response.content()).isEmpty();
        assertThat(response.page()).isEqualTo(1);
    }

    @Test
    void enforcesOwnershipAndValidationBeforeQueryingLedgerEntries() {
        UUID accountId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Set<RoleName> roles = Set.of(RoleName.ROLE_USER);

        assertThatThrownBy(() -> queryService.getAccountStatement(
                accountId, userId, roles, null, null, null, -1, 20))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_PAGINATION");

        assertThatThrownBy(() -> queryService.getAccountStatement(
                accountId, userId, roles, null, null, null, 0, 0))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_PAGINATION");

        Instant from = Instant.parse("2027-01-03T00:00:00Z");
        Instant to = Instant.parse("2027-01-02T00:00:00Z");
        assertThatThrownBy(() -> queryService.getAccountStatement(
                accountId, userId, roles, from, to, null, 0, 20))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_DATE_RANGE");

        verifyNoInteractions(accountService, ledgerEntryRepository);

        when(accountService.getAccountForCaller(accountId, userId, roles))
                .thenThrow(new ForbiddenOperationException("ACCOUNT_ACCESS_DENIED", "Denied"));
        assertThatThrownBy(() -> queryService.getAccountStatement(
                accountId, userId, roles, null, null, null, 0, 20))
                .isInstanceOf(ForbiddenOperationException.class);

        UUID missingAccountId = UUID.randomUUID();
        when(accountService.getAccountForCaller(missingAccountId, userId, roles))
                .thenThrow(new ResourceNotFoundException("ACCOUNT_NOT_FOUND", "Missing"));
        assertThatThrownBy(() -> queryService.getAccountStatement(
                missingAccountId, userId, roles, null, null, null, 0, 20))
                .isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(ledgerEntryRepository);
    }
}
