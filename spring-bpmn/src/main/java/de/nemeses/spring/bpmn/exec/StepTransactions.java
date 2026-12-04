package de.nemeses.spring.bpmn.exec;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import de.nemeses.spring.bpmn.repository.ProcessStep;

/**
 * Runs the execution of a {@link ProcessStep} in a transaction.
 * <p>
 * The transaction is started with the {@link PlatformTransactionManager} of the application context, not by a proxy;
 * without a transaction manager the work runs without transaction. If the work fails, the transaction is rolled back.
 * A failure of the transaction itself, such as a commit that fails on flushing the changes of the step, is thrown the
 * same way, so {@link BpmnNodeExecutor#failed} records both on the step.
 */
@Component
class StepTransactions {

    private final TransactionOperations transactions;

    StepTransactions(final ObjectProvider<PlatformTransactionManager> transactionManager) {
        final PlatformTransactionManager manager = transactionManager.getIfAvailable();
        this.transactions = manager == null
                ? TransactionOperations.withoutTransaction()
                : new TransactionTemplate(manager);
    }

    /**
     * Runs the work of a step in one transaction. If it throws a {@link ProcessEngineException} or a
     * {@link RuntimeException}, the transaction is rolled back; a {@link RuntimeException} of the transaction itself
     * (begin or commit) is thrown like one of the work.
     *
     * @param work the work
     * @throws ProcessEngineException the exception of the work, or one with its {@link RuntimeException} as cause
     */
    void execute(final StepWork work) throws ProcessEngineException {
        final Exception failure = this.run(work);
        if (failure == null) {
            return;
        }
        if (failure instanceof final ProcessEngineException e) {
            throw e;
        }
        throw new ProcessEngineException(failure.getMessage(), failure);
    }

    /**
     * Runs the work in a transaction.
     *
     * @return the exception of the work or of the transaction, {@code null} if the transaction was committed
     */
    @SuppressWarnings({"checkstyle:IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private Exception run(final StepWork work) {
        try {
            return this.transactions.execute(status -> {
                try {
                    work.run();
                    return null;
                } catch (final ProcessEngineException | RuntimeException e) {
                    status.setRollbackOnly();
                    return e;
                }
            });
        } catch (final RuntimeException e) {
            return e;
        }
    }

    /**
     * The work of a step.
     */
    @FunctionalInterface
    interface StepWork {

        /**
         * @throws ProcessEngineException if the step failed
         */
        void run() throws ProcessEngineException;
    }
}
