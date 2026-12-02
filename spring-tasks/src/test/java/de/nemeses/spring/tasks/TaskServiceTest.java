package de.nemeses.spring.tasks;

import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 *
 */
@SpringBootTest(classes = {TaskConfiguration.class, TaskServiceTest.PersistenceConfiguration.class,
    TestTaskImplementation.class},
    properties = "spring.tasks.pool-size=3")
public class TaskServiceTest {

    @Autowired
    private TaskService taskService;

    @Autowired
    private RecordingTaskPersistence persistence;

    @Autowired
    private TaskProperties properties;

    @Autowired
    private FailingTaskImplementation failing;

    @BeforeEach
    public void resetPersistence() {
        this.persistence.reset();
    }

    @Test
    public void testSchedule() throws InterruptedException {
        this.taskService.trigger("testTaskImplementation", TestPayload.generate());
        final RecordingTaskPersistence.RecordedTask task = this.persistence.awaitFinished();
        Assertions.assertNotNull(task, "task executed");
        Assertions.assertEquals(1, this.persistence.persisted().size(), "one task persisted");
        Assertions.assertEquals("testTaskImplementation", task.beanName(), "bean name persisted");
    }

    @Test
    public void testWorkersStartedWithConfiguredPoolSize() throws InterruptedException {
        Assertions.assertTrue(this.taskService.isRunning(), "workers started with the context");
        Assertions.assertEquals(3, this.persistence.awaitWaiting(3), "one waiting worker per configured thread");
    }

    @Test
    public void testCompleteOnSuccess() throws InterruptedException {
        this.taskService.trigger("testTaskImplementation", TestPayload.generate());
        final RecordingTaskPersistence.RecordedTask task = this.persistence.awaitFinished();
        Assertions.assertNotNull(task, "task executed");
        Assertions.assertTrue(task.completed(), "task completed");
        Assertions.assertNull(task.error(), "task not failed");
    }

    @Test
    public void testFailOnException() throws InterruptedException {
        this.taskService.trigger("failingTaskImplementation", "boom");
        final RecordingTaskPersistence.RecordedTask task = this.persistence.awaitFinished();
        Assertions.assertNotNull(task, "task executed");
        Assertions.assertFalse(task.completed(), "task not completed");
        Assertions.assertInstanceOf(TaskException.class, task.error(), "failure reported");
        Assertions.assertEquals("boom", task.error().getMessage(), "original exception reported");
    }

    @Test
    public void testFailureHandledByImplementation() throws InterruptedException {
        this.failing.failures().clear();
        this.taskService.trigger("failingTaskImplementation", "handled");
        Assertions.assertNotNull(this.persistence.awaitFinished(), "task executed");
        Assertions.assertEquals(List.of("handled"), this.failing.failures(), "failure handed to the implementation");
    }

    @Test
    public void testScheduleWithoutExecutionFails() {
        Assertions.assertThrows(IllegalArgumentException.class,
            () -> this.taskService.schedule("testTaskImplementation", TestPayload.generate(), null),
            "missing execution rejected");
        Assertions.assertTrue(this.persistence.persisted().isEmpty(), "nothing persisted");
    }

    @Test
    public void testTriggerExecutesNow() {
        final long before = System.currentTimeMillis();
        this.taskService.trigger("testTaskImplementation", TestPayload.generate());
        final Date execution = this.persistence.persisted().getFirst().earliestExecution();
        Assertions.assertNotNull(execution, "execution set");
        Assertions.assertTrue(execution.getTime() >= before && execution.getTime() <= System.currentTimeMillis(),
            "executed now");
    }

    @Test
    public void testWaitingTaskExecutedOnceAfterEvent() throws InterruptedException {
        this.taskService.waitFor("testTaskImplementation", TestPayload.generate(), "event");
        this.taskService.waitFor("testTaskImplementation", TestPayload.generate(), "other");
        this.taskService.trigger("testTaskImplementation", TestPayload.generate());
        Assertions.assertNull(this.persistence.awaitFinished().waitingFor(), "only the triggered task executed");
        Assertions.assertEquals(0, this.persistence.finishedCount(), "waiting tasks not executed before the event");

        Assertions.assertEquals(1, this.taskService.deliver("event"), "one task made due");
        final RecordingTaskPersistence.RecordedTask task = this.persistence.awaitFinished();
        Assertions.assertNotNull(task, "waiting task executed");
        Assertions.assertEquals("event", task.waitingFor(), "task waited for the event");
        Assertions.assertTrue(task.completed(), "task completed");

        Assertions.assertEquals(0, this.taskService.deliver("event"), "delivering twice makes nothing due");
        this.taskService.trigger("testTaskImplementation", TestPayload.generate());
        Assertions.assertNull(this.persistence.awaitFinished().waitingFor(), "only the triggered task executed");
        Assertions.assertEquals(0, this.persistence.finishedCount(), "no task executed twice, other one waits");
        Assertions.assertNull(this.persistence.persisted().get(1).earliestExecution(), "other event still waits");
    }

    @Test
    public void testDeliverWithoutWaitingTask() {
        Assertions.assertEquals(0, this.taskService.deliver("nobody"), "no task made due");
    }

    @Test
    public void testBlankEventRejected() {
        Assertions.assertThrows(IllegalArgumentException.class,
            () -> this.taskService.waitFor("testTaskImplementation", TestPayload.generate(), " "), "wait rejected");
        Assertions.assertThrows(IllegalArgumentException.class,
            () -> this.taskService.waitFor("testTaskImplementation", TestPayload.generate(), null), "null rejected");
        Assertions.assertThrows(IllegalArgumentException.class, () -> this.taskService.deliver(""),
            "delivery rejected");
        Assertions.assertTrue(this.persistence.persisted().isEmpty(), "nothing persisted");
    }

    @Test
    public void testWaitForUnknownTaskFails() {
        Assertions.assertThrows(IllegalArgumentException.class,
            () -> this.taskService.waitFor("unknownTask", TestPayload.generate(), "event"), "unknown bean rejected");
        Assertions.assertTrue(this.persistence.persisted().isEmpty(), "nothing persisted");
    }

    @Test
    public void testFailOnUnknownTask() throws InterruptedException {
        this.persistence.persist("unknownTask", null, new Date());
        final RecordingTaskPersistence.RecordedTask task = this.persistence.awaitFinished();
        Assertions.assertNotNull(task, "task taken");
        Assertions.assertInstanceOf(IllegalArgumentException.class, task.error(), "unknown bean reported");
    }

    @Test
    public void testTriggerUnknownTaskFails() {
        final IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class,
            () -> this.taskService.trigger("unknownTask", TestPayload.generate()), "unknown bean rejected");
        Assertions.assertTrue(e.getMessage().contains("unknownTask"), e.getMessage());
        Assertions.assertTrue(this.persistence.persisted().isEmpty(), "nothing persisted");
    }

    @Test
    public void testTriggerNoTaskImplementationFails() {
        final IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class,
            () -> this.taskService.trigger("taskPersistence", TestPayload.generate()), "other bean rejected");
        Assertions.assertTrue(e.getMessage().contains("taskPersistence"), e.getMessage());
        Assertions.assertTrue(this.persistence.persisted().isEmpty(), "nothing persisted");
    }

    @Test
    public void testStopInterruptsWorkers() throws InterruptedException {
        final RecordingTaskPersistence standalone = new RecordingTaskPersistence();
        final TaskService service = new TaskService(standalone,
            TaskServiceTest.tasks(), TaskServiceTest.properties(2));
        service.start();
        service.trigger("testTaskImplementation", TestPayload.generate());
        Assertions.assertTrue(standalone.awaitFinished().completed(), "task completed");
        Assertions.assertEquals(2, standalone.awaitWaiting(2), "both workers waiting again");
        service.stop();
        Assertions.assertFalse(service.isRunning(), "service stopped");
        Assertions.assertEquals(2, standalone.interrupted(), "every waiting worker interrupted");
        Assertions.assertEquals(0, standalone.waiting(), "no worker left waiting");
    }

    @Test
    public void testPropertiesBound() {
        Assertions.assertEquals(3, this.properties.poolSize(), "configured pool size");
        Assertions.assertEquals(Duration.ofSeconds(1), this.properties.errorBackoff(), "default error backoff");
        Assertions.assertEquals(Duration.ofSeconds(30), this.properties.shutdownTimeout(), "default shutdown timeout");
    }

    @Test
    public void testPoolSizeZeroStartsNoWorker() throws InterruptedException {
        final RecordingTaskPersistence standalone = new RecordingTaskPersistence();
        final TaskService service = new TaskService(standalone,
            TaskServiceTest.tasks(), TaskServiceTest.properties(0));
        service.start();
        Assertions.assertTrue(service.isRunning(), "service running without workers");
        service.trigger("testTaskImplementation", TestPayload.generate());
        Thread.sleep(200);
        Assertions.assertEquals(1, standalone.persisted().size(), "task scheduled");
        Assertions.assertEquals(0, standalone.waiting(), "no worker waiting for tasks");
        Assertions.assertEquals(0, standalone.finishedCount(), "no task executed");
        service.stop();
        Assertions.assertFalse(service.isRunning(), "service stopped");
    }

    @Test
    public void testNegativePoolSizeRejected() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> TaskServiceTest.properties(-1),
            "negative pool size rejected");
    }

    private static StaticListableBeanFactory tasks() {
        return new StaticListableBeanFactory(Map.of("testTaskImplementation", new TestTaskImplementation()));
    }

    private static TaskProperties properties(final int poolSize) {
        return new TaskProperties(poolSize, Duration.ofMillis(100), Duration.ofSeconds(5));
    }

    /**
     * Provides the test persistence and a failing task.
     */
    @Configuration
    static class PersistenceConfiguration {

        @Bean
        RecordingTaskPersistence taskPersistence() {
            return new RecordingTaskPersistence();
        }

        @Bean
        FailingTaskImplementation failingTaskImplementation() {
            return new FailingTaskImplementation();
        }
    }

    /**
     * Task that always fails with its payload as message and records the payloads of its failures.
     */
    static class FailingTaskImplementation implements TaskImplementation<String> {

        private final List<String> failures = new CopyOnWriteArrayList<>();

        @Override
        public void execute(final String payload) throws TaskException {
            throw new TaskException(payload);
        }

        @Override
        public void failed(final String payload, final Exception error) {
            this.failures.add(payload);
        }

        List<String> failures() {
            return this.failures;
        }

        @Override
        public String serializePayload(final String payload) {
            return payload;
        }

        @Override
        public String deserializePayload(final String serializedPayload) {
            return serializedPayload;
        }
    }
}
