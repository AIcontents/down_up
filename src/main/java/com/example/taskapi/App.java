package com.example.taskapi;

import com.example.taskapi.repository.Database;
import com.example.taskapi.repository.JdbcTaskRepository;
import com.example.taskapi.service.DefaultTaskService;
import com.example.taskapi.web.HttpServerAdapter;
import com.example.taskapi.web.TaskController;

import javax.sql.DataSource;
import java.time.Clock;

/** Wires the layers together: HTTP adapter -> controller -> service -> JDBC repository -> H2. */
public final class App {

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;

        DataSource dataSource = Database.inMemory("taskapi");
        TaskController controller = new TaskController(
                new DefaultTaskService(new JdbcTaskRepository(dataSource), Clock.systemDefaultZone()));

        HttpServerAdapter server = new HttpServerAdapter(controller, port);
        server.start();
        System.out.println("TaskAPI is listening on http://127.0.0.1:" + server.port() + "/api/tasks");
    }

    private App() {
    }
}
