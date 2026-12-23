package com.example.taskapi.repository;

import com.example.taskapi.domain.Priority;
import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class JdbcTaskRepository implements TaskRepository {

    private static final String COLUMNS = "id, title, description, status, priority, due_date, created_at";
    private static final String PRIORITY_RANK = "CASE priority WHEN 'HIGH' THEN 3 WHEN 'MEDIUM' THEN 2 ELSE 1 END";
    private static final String LIST_ORDER = " ORDER BY " + PRIORITY_RANK + " DESC, due_date ASC NULLS LAST, id ASC";
    private static final String OVERDUE_CONDITION = "due_date < ? AND status IN ('NEW', 'IN_PROGRESS')";

    private final DataSource dataSource;

    public JdbcTaskRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public Task save(Task task) {
        return task.getId() == null ? insert(task) : update(task);
    }

    private Task insert(Task task) {
        String sql = "INSERT INTO tasks (title, description, status, priority, due_date, created_at) VALUES (?, ?, ?, ?, ?, ?)";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, task.getTitle());
            ps.setString(2, task.getDescription());
            ps.setString(3, task.getStatus().name());
            ps.setString(4, task.getPriority().name());
            setDate(ps, 5, task.getDueDate());
            ps.setObject(6, LocalDateTime.ofInstant(task.getCreatedAt(), ZoneOffset.UTC));
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new RepositoryException("No generated key returned for the new task", null);
                }
                Task saved = task.copy();
                saved.setId(keys.getLong(1));
                return saved;
            }
        } catch (SQLException e) {
            throw translate("Failed to insert a task", e);
        }
    }

    private Task update(Task task) {
        String sql = "UPDATE tasks SET title = ?, description = ?, status = ?, priority = ?, due_date = ? WHERE id = ?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, task.getTitle());
            ps.setString(2, task.getDescription());
            ps.setString(3, task.getStatus().name());
            ps.setString(4, task.getPriority().name());
            setDate(ps, 5, task.getDueDate());
            ps.setLong(6, task.getId());
            if (ps.executeUpdate() == 0) {
                throw new RepositoryException("Task " + task.getId() + " does not exist", null);
            }
            return task.copy();
        } catch (SQLException e) {
            throw translate("Failed to update a task", e);
        }
    }

    @Override
    public Optional<Task> findById(long id) {
        String sql = "SELECT " + COLUMNS + " FROM tasks WHERE id = ?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new RepositoryException("Failed to load a task", e);
        }
    }

    @Override
    public List<Task> findPage(TaskStatus status, int page, int size) {
        if (page < 0 || size < 1) {
            // Fail fast with a clear message instead of leaving the verdict (and the SQL text in the error) to the database engine.
            throw new IllegalArgumentException("page must be >= 0 and size must be >= 1 (page=" + page + ", size=" + size + ")");
        }
        String sql = "SELECT " + COLUMNS + " FROM tasks"
                + (status != null ? " WHERE status = ?" : "")
                + LIST_ORDER + " LIMIT ? OFFSET ?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            int index = 1;
            if (status != null) {
                ps.setString(index++, status.name());
            }
            ps.setInt(index++, size);
            ps.setLong(index, (long) page * size);
            return readAll(ps);
        } catch (SQLException e) {
            throw new RepositoryException("Failed to list tasks", e);
        }
    }

    @Override
    public long count(TaskStatus status) {
        String sql = "SELECT COUNT(*) FROM tasks" + (status != null ? " WHERE status = ?" : "");
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            if (status != null) {
                ps.setString(1, status.name());
            }
            return readCount(ps);
        } catch (SQLException e) {
            throw new RepositoryException("Failed to count tasks", e);
        }
    }

    @Override
    public List<Task> findOverdue(LocalDate today) {
        String sql = "SELECT " + COLUMNS + " FROM tasks WHERE " + OVERDUE_CONDITION
                + " ORDER BY due_date ASC, " + PRIORITY_RANK + " DESC, id ASC";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setObject(1, today);
            return readAll(ps);
        } catch (SQLException e) {
            throw new RepositoryException("Failed to load overdue tasks", e);
        }
    }

    @Override
    public long countOverdue(LocalDate today) {
        String sql = "SELECT COUNT(*) FROM tasks WHERE " + OVERDUE_CONDITION;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setObject(1, today);
            return readCount(ps);
        } catch (SQLException e) {
            throw new RepositoryException("Failed to count overdue tasks", e);
        }
    }

    @Override
    public Map<TaskStatus, Long> countByStatus() {
        String sql = "SELECT status, COUNT(*) FROM tasks GROUP BY status";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            Map<TaskStatus, Long> result = new EnumMap<>(TaskStatus.class);
            while (rs.next()) {
                result.put(TaskStatus.valueOf(rs.getString(1)), rs.getLong(2));
            }
            return result;
        } catch (SQLException e) {
            throw new RepositoryException("Failed to count tasks by status", e);
        }
    }

    @Override
    public boolean existsActiveWithTitle(String title, Long excludeId) {
        String sql = "SELECT COUNT(*) FROM tasks WHERE LOWER(title) = LOWER(?) AND status IN ('NEW', 'IN_PROGRESS')"
                + (excludeId != null ? " AND id <> ?" : "");
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, title);
            if (excludeId != null) {
                ps.setLong(2, excludeId);
            }
            return readCount(ps) > 0;
        } catch (SQLException e) {
            throw new RepositoryException("Failed to check the title", e);
        }
    }

    @Override
    public void deleteById(long id) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement("DELETE FROM tasks WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RepositoryException("Failed to delete a task", e);
        }
    }

    /** SQLSTATE 23505 is "unique violation" in the SQL standard, PostgreSQL and H2. */
    private static RepositoryException translate(String message, SQLException e) {
        return "23505".equals(e.getSQLState())
                ? new UniqueConstraintViolationException(message, e)
                : new RepositoryException(message, e);
    }

    private static void setDate(PreparedStatement ps, int index, LocalDate date) throws SQLException {
        if (date == null) {
            ps.setNull(index, Types.DATE);
        } else {
            ps.setObject(index, date);
        }
    }

    private static List<Task> readAll(PreparedStatement ps) throws SQLException {
        List<Task> tasks = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                tasks.add(map(rs));
            }
        }
        return tasks;
    }

    private static long readCount(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static Task map(ResultSet rs) throws SQLException {
        LocalDateTime created = rs.getObject("created_at", LocalDateTime.class);
        return new Task(
                rs.getLong("id"),
                rs.getString("title"),
                rs.getString("description"),
                TaskStatus.valueOf(rs.getString("status")),
                Priority.valueOf(rs.getString("priority")),
                rs.getObject("due_date", LocalDate.class),
                created.toInstant(ZoneOffset.UTC));
    }
}
