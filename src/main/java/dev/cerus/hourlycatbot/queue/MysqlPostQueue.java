package dev.cerus.hourlycatbot.queue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import javax.imageio.ImageIO;
import javax.sql.DataSource;

public class MysqlPostQueue implements PostQueue {

    private final ExecutorService executorService;
    private final DataSource dataSource;

    public MysqlPostQueue(ExecutorService executorService, DataSource dataSource) {
        this.executorService = executorService;
        this.dataSource = dataSource;

        execute(con -> {
            try (PreparedStatement ps = con.prepareStatement("CREATE TABLE IF NOT EXISTS queue (id BIGINT AUTO_INCREMENT PRIMARY KEY, image LONGBLOB, alt TEXT, source TEXT, media VARCHAR(128), created BIGINT, queued INT DEFAULT 0)")) {
                ps.executeUpdate();
            }
            return null;
        });
    }

    @Override
    public CompletableFuture<QueuedPost> popNext() {
        return execute(con -> {
            try (PreparedStatement ps = con.prepareStatement("SELECT * FROM queue WHERE queued = 1 ORDER BY created ASC LIMIT 1")) {
                ResultSet rs = ps.executeQuery();
                if (rs.next()) {
                    QueuedPost queuedPost = fromResultSet(rs);
                    disallowPost(queuedPost.id()).join();
                    return queuedPost;
                }
            }
            return null;
        });
    }

    @Override
    public CompletableFuture<QueuedPost> findById(long id) {
        return execute(con -> {
            try (PreparedStatement ps = con.prepareStatement("SELECT * FROM queue WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return fromResultSet(rs);
                    }
                }
            }
            return null;
        });
    }

    private QueuedPost fromResultSet(ResultSet rs) throws SQLException {
        return new QueuedPost(
                rs.getLong("id"),
                rs.getBytes("image"),
                rs.getString("alt"),
                rs.getString("source"),
                rs.getString("media")
        );
    }

    @Override
    public CompletableFuture<Long> enqueue(byte[] image, String alt, String source, String media) {
        return execute(con -> {
            try (PreparedStatement ps = con.prepareStatement("INSERT INTO queue (image, alt, source, media, created) VALUES (?, ?, ?, ?, ?)", PreparedStatement.RETURN_GENERATED_KEYS)) {
                ps.setBytes(1, image);
                ps.setString(2, alt);
                ps.setString(3, source);
                ps.setString(4, media);
                ps.setLong(5, System.currentTimeMillis());
                ps.executeUpdate();

                try (ResultSet rs = ps.getGeneratedKeys()) {
                    if (rs.next()) {
                        return rs.getLong(1);
                    }
                }
            }
            return null;
        });
    }

    @Override
    public CompletableFuture<Boolean> updatePostAlt(long id, String alt) {
        return execute(con -> {
            try (PreparedStatement ps = con.prepareStatement("UPDATE queue SET alt = ? WHERE id = ?")) {
                ps.setString(1, alt);
                ps.setLong(2, id);
                return ps.executeUpdate() > 0;
            }
        });
    }

    @Override
    public CompletableFuture<Void> allowPost(long id) {
        return execute(con -> {
            try (PreparedStatement ps = con.prepareStatement("UPDATE queue SET queued = 1 WHERE id = ?")) {
                ps.setLong(1, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    @Override
    public CompletableFuture<Void> disallowPost(long id) {
        return execute(con -> {
            try (PreparedStatement ps = con.prepareStatement("DELETE FROM queue WHERE id = ?")) {
                ps.setLong(1, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    @Override
    public CompletableFuture<Long> countPostsPending() {
        return execute(con -> {
            try (PreparedStatement statement = con.prepareStatement("SELECT COUNT(*) FROM queue WHERE queued = 0");
                 ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return resultSet.getLong(1);
                }
            }
            return 0L;
        });
    }

    @Override
    public CompletableFuture<Long> countPostsQueued() {
        return execute(con -> {
            try (PreparedStatement statement = con.prepareStatement("SELECT COUNT(*) FROM queue WHERE queued = 1");
                 ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return resultSet.getLong(1);
                }
            }
            return 0L;
        });
    }

    private <T> CompletableFuture<T> execute(Action<T> action) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection con = dataSource.getConnection()) {
                return action.run(con);
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        }, executorService);
    }

    private interface Action<T> {

        T run(Connection con) throws SQLException;
    }
}
