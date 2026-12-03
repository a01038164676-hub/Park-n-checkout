package com.pnc.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.SQLException;

import org.h2.tools.Server;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * DBeaver 접속용 H2 TCP 서버 (local 프로필 = H2 파일 DB 일 때만)
 *
 * 서버가 쓰는 DB 파일(./data/pnc.mv.db)을 DBeaver 가 직접 열면
 *  - 경로를 조금만 틀려도 H2 가 빈 DB 를 새로 만들어 "테이블이 하나도 없는" 상태가 되고
 *  - DBeaver 의 H2 드라이버 버전이 서버(2.3.232)와 다르면 파일 형식 오류가 나며
 *  - 서버보다 DBeaver 가 먼저 파일을 열면 서버가 "Database may be already in use" 로 실패할 수 있습니다.
 * 그래서 서버가 직접 localhost 전용 접속 포트(기본 9092)를 열고, DBeaver 는 그 포트로만 접속하게 합니다.
 * 서버 시작 로그에 DBeaver 에 붙여 넣을 URL 을 그대로 출력합니다.
 *
 * - 다른 PC 에서는 접속할 수 없습니다(-tcpAllowOthers 를 쓰지 않음).
 * - 이미 있는 DB 에만 접속됩니다(-ifExists): 이름을 틀리면 빈 DB 를 만드는 대신 오류가 납니다.
 * - 포트가 이미 쓰이고 있으면 경고만 남기고 서버는 계속 실행됩니다.
 */
@Component
@Profile("local")
public class H2DbeaverServer implements ApplicationListener<ApplicationReadyEvent>, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(H2DbeaverServer.class);
    private static final String FILE_PREFIX = "jdbc:h2:file:";

    private final String datasourceUrl;
    private final boolean enabled;
    private final int port;

    private Server server;

    public H2DbeaverServer(@Value("${spring.datasource.url:}") String datasourceUrl,
                           @Value("${pnc.h2-tcp.enabled:true}") boolean enabled,
                           @Value("${pnc.h2-tcp.port:9092}") int port) {
        this.datasourceUrl = datasourceUrl == null ? "" : datasourceUrl.trim();
        this.enabled = enabled;
        this.port = port;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (!enabled || server != null || !datasourceUrl.startsWith(FILE_PREFIX)) {
            return; // 메모리 DB(테스트)나 MySQL 이면 아무것도 하지 않음
        }
        Path db = dbPath(datasourceUrl);
        Path dir = db.getParent();
        String name = db.getFileName().toString();
        Path file = dir.resolve(name + ".mv.db");

        try {
            server = Server.createTcpServer("-tcpPort", String.valueOf(port), "-tcpDaemon", "-ifExists",
                    "-baseDir", dir.toString()).start();
        } catch (SQLException e) {
            log.warn("[DBeaver] H2 접속 포트 {} 를 열지 못했습니다: {}", port, e.getMessage());
            log.warn("[DBeaver] 이 서버가 이미 한 번 더 실행 중이거나 다른 프로그램이 포트를 쓰는 중일 수 있습니다. "
                    + "IntelliJ 실행 창에서 이전 실행을 모두 중지하거나 pnc-secret.yml 에 pnc.h2-tcp.port 를 다른 번호로 지정하세요.");
            return;
        }

        log.info("[DBeaver] ------------------------------------------------------------");
        log.info("[DBeaver] DB 파일 : {} ({})", file, Files.exists(file) ? "있음" : "아직 없음");
        log.info("[DBeaver] 접속 URL: jdbc:h2:tcp://localhost:{}/{}", port, name);
        log.info("[DBeaver] 사용자  : sa / 비밀번호: (비움)   * PNC 서버가 켜져 있는 동안만 접속됩니다");
        log.info("[DBeaver] ------------------------------------------------------------");
    }

    /** jdbc:h2:file:./data/pnc;MODE=... -> 절대경로 .../data/pnc (H2 와 같은 방식으로 실행 폴더 기준) */
    static Path dbPath(String url) {
        String spec = url.substring(FILE_PREFIX.length());
        int semi = spec.indexOf(';');
        String p = semi < 0 ? spec : spec.substring(0, semi);
        if (p.startsWith("~")) {
            p = System.getProperty("user.home") + p.substring(1);
        }
        return Paths.get(p).toAbsolutePath().normalize();
    }

    @Override
    public void destroy() {
        if (server != null) {
            server.stop();
            server = null;
        }
    }
}
