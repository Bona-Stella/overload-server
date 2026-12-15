package com.overload.overload_server.account;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountProvisioningServiceTests {

	private final AccountRepository repository = mock(AccountRepository.class);
	private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
	private final AccountProvisioningService service = new AccountProvisioningService(repository, manager);
	private final VerifiedIdentity identity = VerifiedIdentity.email("account@example.com");

	@Test
	void losingClaimDoesNotSeedEitherAccount() {
		var loser = new Account(UUID.randomUUID(), 0, null);
		var winner = new Account(UUID.randomUUID(), 0, null);
		var losingTransaction = new SimpleTransactionStatus();
		when(manager.getTransaction(any())).thenReturn(losingTransaction, new SimpleTransactionStatus());
		when(repository.findByIdentity(identity, null)).thenReturn(Optional.empty(), Optional.of(winner));
		when(repository.createUser(null)).thenReturn(loser);
		when(repository.claimIdentity(loser, identity, 0)).thenReturn(false);

		assertThat(service.provision(identity, null)).isEqualTo(winner);
		assertThat(losingTransaction.isRollbackOnly()).isTrue();
		verify(repository, never()).insertInitialWorkoutData(any(), anyLong());
	}

	@Test
	void existingCredentialFromTheAttemptGenerationDoesNotLockTheGlobalBoundary() {
		var existing = new Account(UUID.randomUUID(), 0, null);
		when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		when(repository.findByIdentity(identity, 2L)).thenReturn(Optional.of(existing));

		assertThat(service.provisionForLogin(identity, 2, null)).isEqualTo(existing);
		assertThat(service.provisionForLogin(identity, 2, new SignupDocuments("1.0", "1.0").presentedNow())).isEqualTo(existing);
		verify(repository, never()).recordSignupDocuments(any(), any());
		verify(repository, never()).lockLoginGeneration();
		verify(repository, never()).createUser(any());
	}

	@Test
	void olderAttemptCannotCreateAnAccountAfterTheBoundaryAdvances() {
		when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		when(repository.findByIdentity(identity, 2L)).thenReturn(Optional.empty());
		when(repository.lockLoginGeneration()).thenReturn(3L);

		assertThatThrownBy(() -> service.provisionForLogin(identity, 2, null))
				.isInstanceOf(AccountProvisioningService.LoginAttemptSuperseded.class);
		verify(repository, never()).createUser(any());
	}

	@Test
	void firstSignupRequiresTheCurrentVersionsBeforeCreatingTheAccount() {
		when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		when(repository.findByIdentity(identity, 2L)).thenReturn(Optional.empty());
		when(repository.lockLoginGeneration()).thenReturn(2L);

		assertThatThrownBy(() -> service.provisionForLogin(identity, 2, null))
				.isInstanceOf(AccountProvisioningService.SignupDocumentsRequired.class);
		assertThatThrownBy(() -> service.provisionForLogin(identity, 2, new SignupDocuments("1.0", "0.9").presentedNow()))
				.isInstanceOf(AccountProvisioningService.SignupDocumentsRequired.class);
		verify(repository, never()).createUser(any());
		verify(repository, never()).recordSignupDocuments(any(), any());
	}

	@Test
	void seedFailureRollsBackTheProvisioningTransaction() {
		var account = new Account(UUID.randomUUID(), 0, null);
		var transaction = new SimpleTransactionStatus();
		var failure = new DataIntegrityViolationException("seed failed");
		when(manager.getTransaction(any())).thenReturn(transaction);
		when(repository.findByIdentity(identity, null)).thenReturn(Optional.empty());
		when(repository.createUser(null)).thenReturn(account);
		when(repository.claimIdentity(account, identity, 0)).thenReturn(true);
		doThrow(failure).when(repository).insertInitialWorkoutData(account.id(), account.dataGeneration());

		assertThatThrownBy(() -> service.provision(identity, null)).isSameAs(failure);
		verify(manager).rollback(transaction);
		verify(manager, never()).commit(any());
	}
}
