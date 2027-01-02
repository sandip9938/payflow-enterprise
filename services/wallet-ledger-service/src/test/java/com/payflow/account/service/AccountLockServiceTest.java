package com.payflow.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.payflow.account.domain.Account;
import com.payflow.account.repository.AccountRepository;
import com.payflow.common.exception.ResourceNotFoundException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AccountLockServiceTest {

    @Mock
    private AccountRepository accountRepository;

    private AccountLockService lockService;

    @BeforeEach
    void setUp() {
        lockService = new AccountLockService(accountRepository);
    }

    @Test
    void lockAccountsDeduplicatesAndSortsUnsignedAscendingMatchingPostgresUuidOrder() {
        // High-bit UUID (>= 0x8000...) sorts AFTER 7fff... in PostgreSQL unsigned UUID order
        UUID lowId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID midId = UUID.fromString("7fffffff-ffff-ffff-ffff-ffffffffffff");
        UUID highId = UUID.fromString("80000000-0000-0000-0000-000000000001");
        UUID maxId = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");

        Account low = accountWithId(lowId, "PFW-P-0001");
        Account mid = accountWithId(midId, "PFW-P-0002");
        Account high = accountWithId(highId, "PFW-P-0003");
        Account max = accountWithId(maxId, "PFW-P-0004");

        List<UUID> expectedOrder = List.of(lowId, midId, highId, maxId);
        when(accountRepository.findAllByIdInOrderByIdAscForUpdate(expectedOrder))
                .thenReturn(List.of(low, mid, high, max));

        Map<UUID, Account> result = lockService.lockAccounts(
                List.of(maxId, highId, lowId, midId, highId, lowId));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<UUID>> captor = ArgumentCaptor.forClass(List.class);
        verify(accountRepository).findAllByIdInOrderByIdAscForUpdate(captor.capture());
        assertThat(captor.getValue()).containsExactly(lowId, midId, highId, maxId);
        assertThat(result.keySet()).containsExactly(lowId, midId, highId, maxId);
    }

    @Test
    void lockAccountsRejectsEmptyNullElementsAndMissingAccounts() {
        assertThatThrownBy(() -> lockService.lockAccounts(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> lockService.lockAccounts(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> lockService.lockAccounts(Arrays.asList(UUID.randomUUID(), null)))
                .isInstanceOf(NullPointerException.class);

        UUID idA = UUID.fromString("00000000-0000-0000-0000-000000000010");
        UUID idB = UUID.fromString("00000000-0000-0000-0000-000000000020");
        when(accountRepository.findAllByIdInOrderByIdAscForUpdate(List.of(idA, idB)))
                .thenReturn(List.of(accountWithId(idA, "PFW-P-0010")));

        assertThatThrownBy(() -> lockService.lockAccounts(List.of(idB, idA)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining(idB.toString());
    }

    private static Account accountWithId(UUID id, String number) {
        Account account = Account.createPersonal(number, UUID.randomUUID(), "INR");
        ReflectionTestUtils.setField(account, "id", id);
        return account;
    }
}
