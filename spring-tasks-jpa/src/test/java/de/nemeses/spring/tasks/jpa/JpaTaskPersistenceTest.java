package de.nemeses.spring.tasks.jpa;

import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.OptionalLong;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import de.nemeses.spring.tasks.TaskPersistence;
import de.nemeses.spring.tasks.TaskPersistence.TaskInfo;
import de.nemeses.spring.tasks.jpa.application.TestApplication;

/**
 * Tests the auto-configured {@link JpaTaskPersistence} against an H2 database.
 */
@SpringBootTest(classes = TestApplication.class,
        properties = { "spring.jpa.hibernate.ddl-auto=create-drop", "spring.tasks.jpa.max-results=2" })
class JpaTaskPersistenceTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @Autowired
    private TaskPersistence persistence;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clear() {
        this.jdbc.update("delete from spring_tasks");
    }

    @Test
    void testAutoConfiguration() {
        Assertions.assertInstanceOf(JpaTaskPersistence.class, this.persistence);
    }

    @Test
    void testInstanceRegistered() {
        final Long instanceId = ((JpaTaskPersistence) this.persistence).instanceId();
        Assertions.assertNotNull(instanceId);
        Assertions.assertEquals(1, this.jdbc.queryForObject(
                "select count(*) from spring_tasks_instance where id = ?", Integer.class, instanceId));
    }

    @Test
    void testPersistAndClaim() {
        final Date due = new Date(System.currentTimeMillis() - 1000L);
        this.persistence.persist("claimed", "{\"a\":1}", due);
        Assertions.assertNull(this.runningOn("claimed"));

        final TaskInfo task = this.next();

        Assertions.assertEquals("claimed", task.beanName());
        Assertions.assertEquals("{\"a\":1}", task.payload());
        Assertions.assertEquals(due.getTime(), task.earliestExecution().getTime());
        Assertions.assertEquals(((JpaTaskPersistence) this.persistence).instanceId(), this.runningOn("claimed"));
        task.complete();
    }

    @Test
    void testCompleteDeletes() {
        this.persistence.persist("completed", null, new Date());

        final TaskInfo task = this.next();
        Assertions.assertNull(task.payload());
        task.complete();

        Assertions.assertEquals(0, this.count("completed"));
    }

    @Test
    void testRemoveDeletesUnclaimedTasksOfKey() {
        this.persistence.persist("keyed", null, new Date(), "key");
        final TaskInfo claimed = this.next();
        final Date future = new Date(System.currentTimeMillis() + 3_600_000L);
        this.persistence.persist("keyed", null, future, "key");
        this.persistence.persist("keyed", null, future, "key");
        this.persistence.persist("keyed", null, future, "otherKey");
        this.persistence.persist("keyed", null, future);
        this.persistence.persist("other", null, future, "key");

        Assertions.assertEquals(2, this.persistence.remove("keyed", "key"));

        Assertions.assertEquals(3, this.count("keyed"));
        Assertions.assertEquals(1, this.count("other"));
        Assertions.assertEquals(0, this.persistence.remove("keyed", "key"));
        claimed.complete();
        Assertions.assertEquals(2, this.count("keyed"));
    }

    @Test
    void testRemoveDeletesWaitingTasksOfKey() {
        this.persistence.persistWaiting("keyed", null, "event", "key");
        this.persistence.persistWaiting("keyed", null, "event", "otherKey");
        this.persistence.persistWaiting("keyed", null, "event");

        Assertions.assertEquals(1, this.persistence.remove("keyed", "key"));

        Assertions.assertEquals(2, this.count("keyed"));
        Assertions.assertEquals(2, this.persistence.deliver("event"));
    }

    @Test
    void testFailDeletes() {
        this.persistence.persist("failed", null, new Date());

        this.next().fail(new IllegalStateException("broken"));

        Assertions.assertEquals(0, this.count("failed"));
    }

    @Test
    void testTaskWithoutExecutionIsNotClaimed() {
        this.persistence.persist("never", null, null);
        this.persistence.persist("now", null, new Date());

        final TaskInfo task = this.next();

        Assertions.assertEquals("now", task.beanName());
        task.complete();
        Assertions.assertEquals(1, this.count("never"));
        Assertions.assertNull(this.runningOn("never"));
    }

    @Test
    void testFutureTaskIsNotClaimed() {
        this.persistence.persist("future", null, new Date(System.currentTimeMillis() + 3_600_000L));
        this.persistence.persist("now", null, new Date());

        final TaskInfo task = this.next();

        Assertions.assertEquals("now", task.beanName());
        Assertions.assertNull(this.runningOn("future"));
        task.complete();
    }

    @Test
    void testWaitingTaskClaimedAfterEvent() {
        this.persistence.persistWaiting("waiting", "{\"w\":1}", "event");
        this.persistence.persistWaiting("other", null, "otherEvent");
        this.persistence.persist("now", null, new Date());

        final TaskInfo first = this.next();
        Assertions.assertEquals("now", first.beanName());
        Assertions.assertNull(first.waitingFor());
        first.complete();
        Assertions.assertNull(this.execution("waiting"));
        Assertions.assertFalse(this.claimed("waiting"));

        Assertions.assertEquals(1, this.persistence.deliver("event"));
        Assertions.assertNotNull(this.execution("waiting"));

        final TaskInfo task = this.next();
        Assertions.assertEquals("waiting", task.beanName());
        Assertions.assertEquals("{\"w\":1}", task.payload());
        Assertions.assertEquals("event", task.waitingFor());
        Assertions.assertNotNull(task.earliestExecution());
        Assertions.assertEquals(0, this.persistence.deliver("event"), "claimed task not made due again");
        task.complete();

        Assertions.assertEquals(0, this.count("waiting"));
        Assertions.assertNull(this.execution("other"));
        Assertions.assertFalse(this.claimed("other"));
    }

    @Test
    void testDeliverTwiceMakesDueOnce() {
        this.persistence.persistWaiting("waiting", null, "event");

        Assertions.assertEquals(1, this.persistence.deliver("event"));
        final Date execution = this.execution("waiting");
        Assertions.assertEquals(0, this.persistence.deliver("event"), "due task not made due again");
        Assertions.assertEquals(execution, this.execution("waiting"));
    }

    @Test
    void testDeliverWithoutWaitingTask() {
        this.persistence.persist("never", null, null);

        Assertions.assertEquals(0, this.persistence.deliver("nobody"));
        Assertions.assertNull(this.execution("never"));
    }

    @Test
    void testCountDue() {
        Assertions.assertEquals(OptionalLong.of(0), this.persistence.countDue());
        final Date due = new Date(System.currentTimeMillis() - 1000L);
        this.persistence.persist("due", null, due);
        this.persistence.persist("due", null, due);
        this.persistence.persist("due", null, due);
        this.persistence.persist("never", null, null);
        this.persistence.persist("future", null, new Date(System.currentTimeMillis() + 3_600_000L));
        this.persistence.persistWaiting("waiting", null, "event");
        Assertions.assertEquals(OptionalLong.of(3), this.persistence.countDue());

        // claims two tasks (spring.tasks.jpa.max-results)
        this.next().complete();
        Assertions.assertEquals(OptionalLong.of(1), this.persistence.countDue());
        this.next().complete();

        this.persistence.deliver("event");
        Assertions.assertEquals(OptionalLong.of(2), this.persistence.countDue());
    }

    @Test
    void testMaxResultsAndOrder() {
        final long now = System.currentTimeMillis();
        this.persistence.persist("second", null, new Date(now - 1000L));
        this.persistence.persist("third", null, new Date(now - 1000L));
        this.persistence.persist("first", null, new Date(now - 2000L));
        this.persistence.persist("zeroth", null, new Date(now - 3000L));

        final TaskInfo first = this.next();
        Assertions.assertEquals("zeroth", first.beanName());
        Assertions.assertEquals(List.of(true, true, false, false),
                List.of(this.claimed("zeroth"), this.claimed("first"), this.claimed("second"),
                        this.claimed("third")));

        Assertions.assertEquals("first", this.next().beanName());
        Assertions.assertFalse(this.claimed("second"));
        Assertions.assertEquals("second", this.next().beanName());
        Assertions.assertTrue(this.claimed("third"));
        Assertions.assertEquals("third", this.next().beanName());
    }

    private TaskInfo next() {
        return Assertions.assertTimeoutPreemptively(JpaTaskPersistenceTest.TIMEOUT, this.persistence::next);
    }

    private boolean claimed(final String beanName) {
        return this.runningOn(beanName) != null;
    }

    private Long runningOn(final String beanName) {
        return this.jdbc.queryForObject("select running_on from spring_tasks where beanname = ?", Long.class,
                beanName);
    }

    private Date execution(final String beanName) {
        return this.jdbc.queryForObject("select execution from spring_tasks where beanname = ?", Date.class,
                beanName);
    }

    private int count(final String beanName) {
        return this.jdbc.queryForObject("select count(*) from spring_tasks where beanname = ?", Integer.class,
                beanName);
    }
}
