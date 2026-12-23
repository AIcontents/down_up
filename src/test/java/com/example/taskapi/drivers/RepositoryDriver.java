package com.example.taskapi.drivers;

import com.example.taskapi.domain.Priority;
import com.example.taskapi.domain.Task;
import com.example.taskapi.domain.TaskStatus;
import com.example.taskapi.repository.Database;
import com.example.taskapi.repository.JdbcTaskRepository;
import com.example.taskapi.support.Tasks;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * DRIVER for bottom-up stage B1: stands in for everything above the repository.
 * Owns a fresh in-memory H2 database, calls the real {@link JdbcTaskRepository} directly
 * and can look at the tables bypassing it.
 */
public final class RepositoryDriver {

    public final DataSource dataSource;
    public final JdbcTaskRepository repository;

    public RepositoryDriver() {
        dataSource = Database.inMemory("bu_" + UUID.randomUUID().toString().replace("-", ""));
        repository = new JdbcTaskRepository(dataSource);
    }

    public Task insert(String title, TaskStatus status, Priority priority, LocalDate dueDate) {
        return repository.save(Tasks.task(null, title, status, priority, dueDate));
    }

    /** A NEW task with MEDIUM priority and no due date. */
    public Task insertActive(String title) {
        return insert(title, TaskStatus.NEW, Priority.MEDIUM, null);
    }

    /** Raw SQL straight to the database: rows come back as "col1|col2|...". */
    public List<String> rows(String sql) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            int columns = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                StringBuilder row = new StringBuilder();
                for (int i = 1; i <= columns; i++) {
                    row.append(i > 1 ? "|" : "").append(rs.getString(i));
                }
                rows.add(row.toString());
            }
        }
        return rows;
    }

    public void execute(String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
