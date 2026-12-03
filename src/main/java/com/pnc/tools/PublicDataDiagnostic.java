package com.pnc.tools;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 공공데이터 연결 진단 프로그램 (PNC 서버를 켜지 않고 단독 실행)
 *
 * 확인 순서
 *   1. 설정 파일: pnc-secret.yml 의 공공데이터 서비스 키 (형식, 인코딩/디코딩 키 구분)
 *   2. 네트워크: api.data.go.kr / apis.data.go.kr 주소 찾기(DNS) + 443 포트 연결
 *   3. 전국주차장정보표준데이터 API: 1건 요청 → 결과코드, 전체 건수, 응답 시간, 오류 원인 해석
 *   4. 1000건 속도 시험 (서버 동기화와 같은 크기) → 위치(위경도) 없는 비율
 *   5. 한국교통안전공단 실시간 잔여면 API (선택)
 *   6. DB (DBeaver 로 보는 그 DB): 주차장 건수(출처별), 지역별 분포, 중복, 요금 정보 없음, 동기화 기록
 *   7. 결론과 조치 → 화면 출력 + diagnostics/ 폴더에 보고서 파일 저장 (키는 가려서 저장)
 *
 * 실행
 *   IntelliJ: 실행 구성 "PNC 공공데이터 진단" (MySQL 이면 "PNC 공공데이터 진단 (MySQL)")
 *   Gradle  : ./gradlew diagnoseData        (옵션: -PdiagArgs="--profile=mysql --quick")
 * 옵션
 *   --profile=local|mysql   DB 설정 (기본 local = H2 파일 DB)
 *   --quick                 1000건 속도 시험 생략
 *   --no-db                 DB 확인 생략
 *   --no-report             보고서 파일 저장 안 함
 *
 * PNC 서버가 켜져 있어도 됩니다 (H2 는 AUTO_SERVER 로 같은 DB 에 붙고, 아무것도 수정하지 않음 - 읽기 전용).
 */
public final class PublicDataDiagnostic {

    // ------------------------------------------------------------ 결과 모델
    enum State { OK, WARN, FAIL, SKIP }

    static final class Check {
        final String title;
        State state = State.OK;
        final List<String> lines = new ArrayList<>();
        final List<String> fixes = new ArrayList<>();

        Check(String title) { this.title = title; }
        Check line(String s) { lines.add(s); return this; }
        Check fix(String s) { if (!fixes.contains(s)) fixes.add(s); return this; }
        Check state(State s) { if (s.ordinal() > state.ordinal() || s == State.SKIP) state = s; return this; }
    }

    private final List<Check> checks = new ArrayList<>();
    private final StringBuilder report = new StringBuilder();
    private final Map<String, String> conf = new LinkedHashMap<>();
    private final String profile;
    private final boolean quick, noDb, noReport;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private String serviceKey = "";
    private int apiTotal = -1;
    private double missingCoordRatio = -1;
    private long dbPublic = -1;
    private boolean standardApiOk = false;
    /** 포털이 무엇이든 응답했는지 (키 오류라도 응답했으면 네트워크는 정상) */
    private boolean apiReached = false;

    private PublicDataDiagnostic(String[] args) {
        String p = "local";
        boolean q = false, nd = false, nr = false;
        for (String a : args) {
            if (a.startsWith("--profile=")) p = a.substring(10).trim();
            else if (a.equals("--quick")) q = true;
            else if (a.equals("--no-db")) nd = true;
            else if (a.equals("--no-report")) nr = true;
        }
        this.profile = p.isEmpty() ? "local" : p;
        this.quick = q;
        this.noDb = nd;
        this.noReport = nr;
    }

    public static void main(String[] args) {
        PublicDataDiagnostic d = new PublicDataDiagnostic(args);
        int code = d.run();
        System.exit(code);
    }

    private int run() {
        out("==================================================================");
        out(" PNC 공공데이터 연결 진단   " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        out(" 실행 폴더: " + Paths.get("").toAbsolutePath() + "   / DB 설정: " + profile);
        out("==================================================================");

        step("설정 파일 (서비스 키)", this::checkConfig);
        step("전국주차장정보표준데이터 API (1건)", this::checkStandardApi);
        step("네트워크 (DNS / 443 포트)", this::checkNetwork);
        if (quick) skip("1000건 속도 시험", "--quick 옵션으로 생략했습니다.");
        else step("1000건 속도 시험 (서버 동기화와 같은 크기)", this::checkSpeed);
        step("한국교통안전공단 실시간 잔여면 API (선택)", this::checkKotsa);
        if (noDb) skip("DB (DBeaver 로 보는 주차장 데이터)", "--no-db 옵션으로 생략했습니다.");
        else step("DB (DBeaver 로 보는 주차장 데이터)", this::checkDb);

        conclusion();
        if (!noReport) saveReport();
        boolean failed = checks.stream().anyMatch(c -> c.state == State.FAIL);
        return failed ? 1 : 0;
    }

    // ------------------------------------------------------------ 1. 설정
    private void checkConfig(Check c) {
        loadYaml("application.yml");
        loadYaml("application-" + profile + ".yml");
        loadYaml("pnc-secret.yml");
        loadDotEnv();
        // 모든 파일을 읽은 뒤 ${pnc-db.host:localhost} 같은 값을 치환 (pnc-secret.yml 이 마지막에 읽히므로)
        for (Map.Entry<String, String> e : conf.entrySet()) e.setValue(resolve(e.getValue()));
        String raw = conf.getOrDefault("pnc.public-data.service-key", "").trim();
        if (raw.isEmpty()) {
            c.state(State.FAIL).line("pnc.public-data.service-key 가 비어 있습니다.")
                    .fix("src/main/resources/pnc-secret.yml 의 pnc: public-data: service-key: 에 공공데이터포털 [마이페이지 > 개발계정] 의 일반 인증키를 넣으세요.");
            return;
        }
        serviceKey = normalizeKey(raw);
        c.line("서비스 키: " + mask(serviceKey) + " (" + serviceKey.length() + "자)");
        if (raw.contains("%")) {
            c.line("포털의 '인코딩 키'(%2B 등 포함)입니다. 진단과 PNC 서버 모두 자동으로 풀어서 사용합니다.");
        } else if (serviceKey.matches("[0-9a-fA-F]{64}")) {
            c.line("형식: 64자리 16진수 키 (최근 발급 형식)");
        } else if (serviceKey.contains("+") || serviceKey.contains("/") || serviceKey.endsWith("=")) {
            c.line("형식: '디코딩 키'(+ / = 포함). 정상 형식입니다.");
        } else {
            c.state(State.WARN).line("형식이 일반적인 공공데이터 키와 다릅니다. 앞뒤 공백이나 따옴표가 섞이지 않았는지 확인하세요.");
        }
        if (raw.startsWith("\"") || raw.endsWith("\"") || raw.contains(" ")) {
            c.state(State.WARN).line("키 앞뒤에 따옴표/공백이 들어간 것 같습니다.").fix("service-key: \"키값\" 처럼 따옴표 안에 키만 넣으세요.");
        }
        c.line("표준데이터 주소: " + standardUrl());
    }

    // ------------------------------------------------------------ 2. 네트워크
    private void checkNetwork(Check c) {
        for (String host : new String[]{"api.data.go.kr", "apis.data.go.kr"}) {
            try {
                InetAddress[] addrs = InetAddress.getAllByName(host);
                long t0 = System.currentTimeMillis();
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress(addrs[0], 443), 5000);
                }
                c.line(host + " → " + addrs[0].getHostAddress() + " 연결 OK (" + (System.currentTimeMillis() - t0) + "ms)");
            } catch (java.net.UnknownHostException e) {
                c.state(State.FAIL).line(host + " 주소를 찾지 못했습니다 (DNS).")
                        .fix("인터넷 연결을 확인하세요. 학교/회사 네트워크면 DNS 차단일 수 있으니 휴대폰 핫스팟으로 다시 시험해 보세요.");
            } catch (IOException e) {
                c.state(State.FAIL).line(host + ":443 연결 실패: " + e.getMessage())
                        .fix("방화벽/백신/프록시가 Java 의 외부 연결(443)을 막는지 확인하세요. 핫스팟으로 시험하면 네트워크 문제인지 바로 구분됩니다.");
            }
        }
        if (apiReached && c.state == State.FAIL) {
            // 직접 확인은 실패했지만 API 는 응답함 = 프록시/보안 프로그램을 거쳐 정상 연결되는 환경
            c.state = State.WARN;
            c.fixes.clear();
            c.line("직접 연결 확인은 실패했지만 위 API 가 응답했으므로 연결에는 문제가 없습니다(프록시/보안 프로그램 경유로 보임).");
        }
    }

    // ------------------------------------------------------------ 3. 표준데이터 1건
    private void checkStandardApi(Check c) {
        if (serviceKey.isEmpty()) { c.state(State.SKIP).line("서비스 키가 없어 건너뜁니다."); return; }
        Resp r = get(standardUrl(), Map.of("serviceKey", serviceKey, "pageNo", "1", "numOfRows", "1", "type", "json"), 30);
        if (r.error != null) { networkFail(c, r); return; }
        apiReached = true;
        c.line("HTTP " + r.status + ", " + r.ms + "ms");
        String body = r.body.trim();
        if (!body.startsWith("{")) {
            explainXmlError(c, body);
            return;
        }
        String code = find(body, "\"resultCode\"\\s*:\\s*\"?([0-9A-Za-z_]+)");
        String msg = find(body, "\"resultMsg\"\\s*:\\s*\"([^\"]*)\"");
        String total = find(body, "\"totalCount\"\\s*:\\s*\"?(\\d+)");
        c.line("resultCode " + code + " / " + msg);
        if (code != null && !code.equals("00") && !code.equals("0")) {
            c.state(State.FAIL);
            explainResultCode(c, code);
            return;
        }
        apiTotal = total == null ? -1 : Integer.parseInt(total);
        standardApiOk = true;
        c.line("전체 주차장 수(totalCount): " + fmt(apiTotal) + "건");
        String name = find(body, "\"prkplceNm\"\\s*:\\s*\"([^\"]*)\"");
        String lat = find(body, "\"latitude\"\\s*:\\s*\"([^\"]*)\"");
        String lng = find(body, "\"longitude\"\\s*:\\s*\"([^\"]*)\"");
        String date = find(body, "\"referenceDate\"\\s*:\\s*\"([^\"]*)\"");
        c.line("예시 1건: " + name + " (" + lat + ", " + lng + "), 데이터 기준일 " + date);
        if (r.ms > 15000) c.state(State.WARN).line("1건 요청에 15초 이상 걸렸습니다. 포털이 느린 시간대일 수 있습니다.");
    }

    // ------------------------------------------------------------ 4. 1000건
    private void checkSpeed(Check c) {
        if (!standardApiOk) { c.state(State.SKIP).line("1건 요청이 실패해 건너뜁니다."); return; }
        out("   (1000건 받는 중... 최대 90초)");
        Resp r = get(standardUrl(), Map.of("serviceKey", serviceKey, "pageNo", "1", "numOfRows", "1000", "type", "json"), 90);
        if (r.error != null) {
            c.state(State.FAIL).line("1000건 요청 실패: " + r.error)
                    .fix("1건은 되는데 1000건이 실패하면 응답이 느린 것입니다. application.yml 의 pnc.public-data.rows-per-page 를 500 으로 줄여 보세요.");
            return;
        }
        int items = count(r.body, "\"prkplceNm\"");
        int noCoord = 0;
        Matcher m = Pattern.compile("\"latitude\"\\s*:\\s*\"([^\"]*)\"\\s*,\\s*\"longitude\"\\s*:\\s*\"([^\"]*)\"").matcher(r.body);
        int pairs = 0;
        while (m.find()) {
            pairs++;
            if (!validCoord(m.group(1), m.group(2))) noCoord++;
        }
        if (pairs == 0) { // 필드 순서가 다를 때: 위도만 확인
            Matcher m2 = Pattern.compile("\"latitude\"\\s*:\\s*\"([^\"]*)\"").matcher(r.body);
            while (m2.find()) { pairs++; if (!validCoord(m2.group(1), "127")) noCoord++; }
        }
        missingCoordRatio = pairs == 0 ? -1 : (double) noCoord / pairs;
        c.line(fmt(items) + "건 수신, " + fmt(r.body.length() / 1024) + "KB, " + String.format(Locale.ROOT, "%.1f", r.ms / 1000.0) + "초");
        if (missingCoordRatio >= 0) {
            c.line("위치(위경도)가 없거나 잘못된 건: " + noCoord + "건 (" + pct(missingCoordRatio) + ") → 지도에 올릴 수 없어 서버가 저장하지 않음");
        }
        if (r.ms > 60000) c.state(State.WARN).line("60초(서버 제한)를 넘었습니다. 서버 동기화에서 이 페이지가 시간 초과로 실패할 수 있습니다.")
                .fix("rows-per-page 를 500 으로 줄이면 페이지당 시간이 절반이 됩니다.");
        else if (r.ms > 30000) c.state(State.WARN).line("30초를 넘었습니다. 예전 버전 서버(제한 30초)에서는 여기서 동기화가 멈췄을 수 있습니다. 지금 버전은 60초 + 3번 재시도.");
        if (apiTotal > 0) {
            int pages = (int) Math.ceil(apiTotal / 1000.0);
            c.line("전체를 받으려면 " + pages + "페이지 → 예상 시간 약 " + Math.max(1, Math.round(pages * r.ms / 60000.0)) + "분 (+ DB 저장 시간)");
        }
    }

    // ------------------------------------------------------------ 5. 한국교통안전공단
    private void checkKotsa(Check c) {
        if (serviceKey.isEmpty()) { c.state(State.SKIP).line("서비스 키가 없어 건너뜁니다."); return; }
        String base = conf.getOrDefault("pnc.kotsa.base-url", "https://apis.data.go.kr/B553881/Parking_v1")
                + conf.getOrDefault("pnc.kotsa.facility-path", "/PrkSttusInfo");
        String sido = conf.getOrDefault("pnc.kotsa.default-sido-cd", "11");
        Resp r = get(base, Map.of("serviceKey", serviceKey, "pageNo", "1", "numOfRows", "1", "format", "2", "sidoCd", sido), 30);
        if (r.error != null) { c.state(State.WARN).line("연결 실패: " + r.error); return; }
        c.line("HTTP " + r.status + ", " + r.ms + "ms");
        String body = r.body.trim();
        if (r.status == 401 || r.status == 403 || body.contains("SERVICE_KEY_IS_NOT_REGISTERED") || body.contains("Unauthorized")
                || body.contains("Forbidden") || body.contains("SERVICE_ACCESS_DENIED")) {
            c.state(State.WARN).line("이 키로 '한국교통안전공단_전국 주차정보 제공' API 사용 승인이 안 되어 있습니다.")
                    .fix("선택 기능입니다. 실시간 잔여면이 필요하면 공공데이터포털에서 해당 API 를 활용신청하세요(반영까지 1시간 이상). 없어도 검색·예약은 정상 동작합니다.");
            c.line("응답 일부: " + snippet(body));
            return;
        }
        if (r.status >= 400 || !body.startsWith("{")) {
            c.state(State.WARN).line("정상 응답이 아닙니다: " + snippet(body));
            return;
        }
        String total = find(body, "\"totalCount\"\\s*:\\s*\"?(\\d+)");
        c.line("정상 응답 (시도코드 " + sido + ", 시설 " + (total == null ? "?" : fmt(Integer.parseInt(total))) + "곳)");
    }

    // ------------------------------------------------------------ 6. DB
    private void checkDb(Check c) {
        String url = conf.get("spring.datasource.url");
        if (url == null || url.isBlank()) {
            c.state(State.FAIL).line("application-" + profile + ".yml 에서 spring.datasource.url 을 찾지 못했습니다.");
            return;
        }
        String user = conf.getOrDefault("spring.datasource.username", "sa");
        String pw = conf.getOrDefault("spring.datasource.password", "");
        boolean h2 = url.startsWith("jdbc:h2:");
        if (h2 && url.startsWith("jdbc:h2:file:")) {
            Path file = h2File(url);
            c.line("H2 DB 파일: " + file + (Files.exists(file) ? " (있음, " + fmt(fileSizeKb(file)) + "KB)" : " (없음)"));
            if (!Files.exists(file)) {
                c.state(State.FAIL).line("DB 파일이 없습니다.")
                        .fix("PNC 서버를 이 폴더에서 한 번 실행하면 만들어집니다. 다른 폴더에서 실행했다면 그 폴더의 data/pnc.mv.db 를 확인하세요.");
                return;
            }
            url = url + (url.contains("IFEXISTS") ? "" : ";IFEXISTS=TRUE");
        }
        c.line("접속: " + url.replaceAll("password=[^&;]*", "password=***"));
        c.line("계정: " + user + " / 비밀번호 " + (pw.isEmpty() ? "(비어 있음)" : pw.length() + "자")
                + " ← " + credentialSource());
        try (Connection con = DriverManager.getConnection(url, user, pw)) {
            DatabaseMetaData md = con.getMetaData();
            c.line("DB: " + md.getDatabaseProductName() + " " + md.getDatabaseProductVersion());
            if (!tableExists(md, "parking_lot")) {
                c.state(State.FAIL).line("parking_lot 테이블이 없습니다.").fix("PNC 서버를 한 번 실행하면 테이블이 만들어집니다.");
                return;
            }
            try (Statement st = con.createStatement()) {
                Map<String, Long> bySource = new TreeMap<>();
                try (ResultSet rs = st.executeQuery("SELECT source, COUNT(*) FROM parking_lot GROUP BY source")) {
                    while (rs.next()) bySource.put(rs.getString(1), rs.getLong(2));
                }
                dbPublic = bySource.getOrDefault("PUBLIC_DATA", 0L);
                c.line("주차장 건수: " + (bySource.isEmpty() ? "0건" : bySource.toString().replace("=", " ") ) + " (출처별)");
                if (dbPublic == 0) {
                    c.state(State.FAIL).line("공공데이터(PUBLIC_DATA) 주차장이 0건입니다. 지금 지도에 표시할 주차장이 없습니다.");
                } else if (apiTotal > 0) {
                    double expected = apiTotal * (missingCoordRatio >= 0 ? (1 - missingCoordRatio) : 0.95);
                    double cover = dbPublic / expected;
                    c.line("API 전체 " + fmt(apiTotal) + "건 중 위치가 있는 약 " + fmt((long) expected) + "건 대비 " + pct(Math.min(1, cover)));
                    if (cover < 0.9) c.state(State.WARN).line("일부만 들어와 있습니다 (동기화가 중간에 끊긴 흔적).");
                }
                long dup = scalar(st, "SELECT COUNT(*) FROM (SELECT external_id FROM parking_lot WHERE external_id IS NOT NULL "
                        + "GROUP BY external_id HAVING COUNT(*) > 1) t");
                if (dup > 0) c.state(State.WARN).line("같은 주차장번호(external_id)가 2번 이상 들어간 경우: " + dup + "개")
                        .fix("DBeaver 에서 db/useful-queries.sql 의 '중복 주차장' 쿼리로 확인 후 정리하세요.");
                long noFee = scalar(st, "SELECT COUNT(*) FROM parking_lot WHERE source = 'PUBLIC_DATA' AND is_free = FALSE "
                        + "AND base_hourly_fee = 0 AND base_daily_fee = 0");
                if (dbPublic > 0) c.line("요금 정보가 없는 유료 주차장(지도에 P 로 표시): " + fmt(noFee) + "건");
                long kotsa = scalar(st, "SELECT COUNT(*) FROM parking_lot WHERE kotsa_center_id IS NOT NULL");
                c.line("실시간 잔여면 연결된 주차장: " + fmt(kotsa) + "건");
                if (dbPublic > 0) c.line("지역별(상위 10): " + regionTop(st));
            }
            if (tableExists(md, "data_sync_log")) {
                syncLog(c, con);
            } else {
                c.line("동기화 기록 테이블(data_sync_log) 없음 → 최신 버전 서버를 아직 실행하지 않았습니다.");
            }
        } catch (SQLException e) {
            dbFail(c, e, h2);
        }
    }

    private void syncLog(Check c, Connection con) throws SQLException {
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT started_at, finished_at, completed, total_count, fetched, inserted, updated, "
                     + "skipped, failed_pages, error_message FROM data_sync_log ORDER BY started_at DESC")) {
            int n = 0;
            boolean anyCompleted = false;
            while (rs.next()) {
                boolean done = rs.getBoolean(3);
                anyCompleted |= done;
                if (n++ < 3) {
                    c.line("동기화 기록: " + rs.getString(1) + " ~ " + rs.getString(2) + " | " + (done ? "완료" : "미완료")
                            + " | 받음 " + fmt(rs.getLong(5)) + " / 새로 " + fmt(rs.getLong(6)) + " / 갱신 " + fmt(rs.getLong(7))
                            + " / 제외 " + fmt(rs.getLong(8)) + (rs.getInt(9) > 0 ? " / 실패 페이지 " + rs.getInt(9) : "")
                            + (rs.getString(10) != null ? " | " + rs.getString(10) : ""));
                }
            }
            if (n == 0) c.line("동기화 기록: 아직 없음 (서버가 아직 받지 않았거나 받는 중)");
            else if (!anyCompleted) c.state(State.WARN).line("끝까지 완료된 동기화가 한 번도 없습니다.")
                    .fix("PNC 서버를 다시 실행하면 자동으로 이어서 받습니다. 또는 Postman [7. 관리] > 공공데이터 다시 받기.");
        }
    }

    private void dbFail(Check c, SQLException e, boolean h2) {
        String m = String.valueOf(e.getMessage());
        c.state(State.FAIL).line("DB 연결 실패: " + firstLine(m));
        if (m.contains("No suitable driver")) {
            c.fix("JDBC 드라이버가 실행 경로에 없습니다. IntelliJ 실행 구성 'PNC 공공데이터 진단'(모듈 park-n-checkout.main) 또는 ./gradlew diagnoseData 로 실행하세요.");
        } else if (m.contains("Database may be already in use") || m.contains("locked")) {
            c.fix("다른 프로그램(DBeaver 가 파일 경로로 직접 연 연결 등)이 DB 파일을 잡고 있습니다. DBeaver 연결을 끊거나 jdbc:h2:tcp://localhost:9092/pnc 방식으로 바꾸세요.");
        } else if (m.contains("not found")) {
            c.fix("DB 파일 경로가 다릅니다. 이 진단은 프로젝트 폴더에서 실행해야 합니다(작업 디렉터리 = 프로젝트 폴더).");
        } else if (m.contains("Unsupported database file version") || m.contains("file header")) {
            c.fix("DB 파일이 다른 H2 버전으로 만들어졌습니다. DBeaver 가 파일을 직접 열어 변환했을 수 있습니다. data 폴더를 백업한 뒤 지우고 서버를 다시 실행하면 새로 받습니다.");
        } else if (m.contains("Access denied") && "docker".equals(profile)) {
            c.fix("Docker MySQL 계정/비밀번호가 틀립니다. 가장 흔한 원인: 컨테이너를 처음 만든 뒤 .env 의 PNC_DB_PASSWORD 를 바꾼 경우입니다. "
                    + "MySQL 은 처음 만들 때의 비밀번호를 계속 씁니다. README [Docker DB 비밀번호 바꾸기] 를 따르거나, "
                    + "데이터를 지워도 되면 docker compose down -v 후 docker compose up -d 로 새로 만드세요.");
        } else if (m.contains("Access denied")) {
            c.fix("MySQL 계정/비밀번호가 틀립니다. pnc-secret.yml 의 pnc-db.username / password 가 이 PC 에 설치된 MySQL 계정과 같은지 확인하세요. "
                    + "Docker 의 MySQL 을 쓰는 중이라면 이 진단을 --profile=docker 로(실행 구성 'PNC 공공데이터 진단 (Docker MySQL)') 실행하세요.");
        } else if (m.contains("Communications link failure") || m.contains("Connection refused")) {
            c.fix("docker".equals(profile) ? "Docker 의 MySQL 컨테이너가 꺼져 있거나 아직 준비 중입니다. 프로젝트 폴더에서 docker compose up -d 실행 후 "
                    + "docker ps 에서 pnc-mysql 이 (healthy) 인지 확인하세요. 포트는 .env 의 PNC_DB_PORT(기본 3307)입니다."
                    : h2 ? "H2 자동 서버에 연결하지 못했습니다. PNC 서버를 껐다 켜거나 data/pnc.lock.db 파일이 남아 있으면(서버가 꺼진 상태에서) 지우세요."
                    : "MySQL 서버가 꺼져 있거나 포트가 다릅니다. MySQL 서비스와 pnc-db.port 를 확인하세요.");
        }
    }

    // ------------------------------------------------------------ 7. 결론
    private void conclusion() {
        out("");
        out("------------------------------------------------------------------");
        out(" 결론");
        out("------------------------------------------------------------------");
        List<String> lines = new ArrayList<>();
        Check cfg = find("설정 파일"), net = find("네트워크"), api = find("전국주차장정보표준데이터");
        if (cfg != null && cfg.state == State.FAIL) lines.add("서비스 키가 없습니다. pnc-secret.yml 에 키를 넣는 것이 먼저입니다.");
        else if (!apiReached && net != null && net.state == State.FAIL) lines.add("이 PC 에서 공공데이터포털 서버로 연결이 안 됩니다. 코드가 아니라 네트워크(방화벽/DNS/프록시) 문제입니다.");
        else if (api != null && api.state == State.FAIL) lines.add("공공데이터포털이 요청을 거절했습니다. 위 [전국주차장정보표준데이터 API] 의 조치를 따르세요.");
        else if (standardApiOk) {
            lines.add("공공데이터 API 연결은 정상입니다 (전체 " + fmt(apiTotal) + "건).");
            if (dbPublic == 0) lines.add("하지만 DB 에 공공데이터가 0건입니다 → PNC 서버를 실행해 동기화하세요(서버 시작 시 자동, 1~5분). "
                    + "진행은 서버 로그의 [동기화] 줄이나 /data-check.html 에서 볼 수 있습니다.");
            else if (dbPublic > 0) lines.add("DB 에 공공데이터 " + fmt(dbPublic) + "건이 있습니다. 지도에서 해당 지역으로 이동 후 [이 지역 검색]으로 확인하세요.");
        }
        for (Check c : checks) {
            if (c.state == State.FAIL || c.state == State.WARN) {
                for (String f : c.fixes) lines.add("[" + c.title + "] " + f);
            }
        }
        if (lines.isEmpty()) lines.add("확인한 항목에서 문제가 발견되지 않았습니다.");
        for (int i = 0; i < lines.size(); i++) out(" " + (i + 1) + ". " + lines.get(i));
        long ok = checks.stream().filter(c -> c.state == State.OK).count();
        long warn = checks.stream().filter(c -> c.state == State.WARN).count();
        long fail = checks.stream().filter(c -> c.state == State.FAIL).count();
        out("");
        out(" 정상 " + ok + " / 주의 " + warn + " / 실패 " + fail);
    }

    // ------------------------------------------------------------ 오류 해석
    private void explainXmlError(Check c, String body) {
        c.state(State.FAIL);
        String reason = find(body, "<returnReasonCode>([^<]*)</returnReasonCode>");
        String auth = find(body, "<returnAuthMsg>([^<]*)</returnAuthMsg>");
        String code = find(body, "<resultCode>([^<]*)</resultCode>");
        String msg = find(body, "<resultMsg>([^<]*)</resultMsg>");
        c.line("JSON 이 아닌 오류 응답: " + (auth != null ? auth : msg != null ? msg : snippet(body)));
        String key = auth != null ? auth : msg != null ? msg : body;
        if (reason != null) explainResultCode(c, reason);
        else if (code != null) explainResultCode(c, code);
        else if (key.contains("SERVICE_KEY_IS_NOT_REGISTERED")) explainResultCode(c, "30");
        else if (key.contains("Unauthorized") || key.contains("Forbidden")) explainResultCode(c, "20");
        else c.fix("응답 내용을 그대로 공공데이터포털 [마이페이지 > 오류 문의] 에 문의하거나 개발자에게 보고서 파일을 보내 주세요.");
    }

    private void explainResultCode(Check c, String code) {
        switch (code.replaceFirst("^0+(?=\\d)", "")) {
            case "30" -> c.line("원인: 등록되지 않은 서비스 키 (SERVICE_KEY_IS_NOT_REGISTERED)")
                    .fix("① [마이페이지 > 개발계정] 에서 '전국주차장정보표준데이터' 가 승인 상태인지 ② 키를 잘못 복사하지 않았는지 확인하세요. 승인 직후에는 1~2시간 이 오류가 날 수 있습니다.");
            case "20" -> c.line("원인: 서비스 접근 거부 (활용신청 안 됨)")
                    .fix("공공데이터포털에서 '전국주차장정보표준데이터' OpenAPI 를 활용신청하세요.");
            case "22" -> c.line("원인: 하루 호출 한도 초과")
                    .fix("내일 다시 시도하거나 포털에서 운영계정(트래픽 증가)을 신청하세요. 서버를 자주 재시작하며 동기화를 반복하면 한도를 빨리 씁니다.");
            case "31" -> c.line("원인: 활용 기간 만료").fix("포털 [마이페이지 > 개발계정] 에서 활용 기간을 연장하세요.");
            case "32" -> c.line("원인: 등록되지 않은 IP").fix("포털 활용신청 정보에서 IP 제한을 풀거나 이 PC 의 IP 를 등록하세요.");
            case "3" -> c.line("원인: 데이터 없음 (NODATA) - 페이지 번호가 전체 범위를 넘었을 때 정상적으로 나오는 응답입니다.");
            case "1", "2", "4", "99" -> c.line("원인: 공공데이터포털 서버 쪽 오류(" + code + ")").fix("잠시 후 다시 시도하세요. 계속되면 포털 장애입니다.");
            case "10", "11", "12" -> c.line("원인: 요청 주소/파라미터 오류(" + code + ")")
                    .fix("application.yml 의 pnc.public-data.parking-url 이 https://api.data.go.kr/openapi/tn_pubr_prkplce_info_api 인지 확인하세요.");
            default -> c.line("결과코드 " + code).fix("공공데이터포털 오류코드표에서 " + code + " 를 확인하세요.");
        }
    }

    private void networkFail(Check c, Resp r) {
        c.state(State.FAIL).line("요청 실패: " + r.error);
        String e = r.error;
        if (e.contains("timed out") || e.contains("Timeout")) c.fix("응답 시간 초과. 포털이 느리거나 네트워크가 막혀 있습니다. 잠시 후 다시 실행해 보세요.");
        else if (e.contains("PKIX") || e.contains("SSL") || e.contains("certificate"))
            c.fix("보안 연결(SSL) 오류. 학교/회사 보안 프로그램이 HTTPS 를 가로채는 경우입니다. 핫스팟에서 다시 시험하거나 보안 프로그램 인증서를 Java 에 등록해야 합니다.");
        else c.fix("인터넷/방화벽을 확인하세요.");
    }

    // ------------------------------------------------------------ HTTP
    static final class Resp {
        int status;
        String body = "";
        long ms;
        String error;
    }

    private Resp get(String base, Map<String, String> params, int timeoutSec) {
        Resp r = new Resp();
        StringBuilder q = new StringBuilder();
        for (Map.Entry<String, String> e : new TreeMap<>(params).entrySet()) {
            q.append(q.length() == 0 ? "?" : "&").append(e.getKey()).append('=')
                    .append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
        }
        long t0 = System.currentTimeMillis();
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(base.trim() + q))
                    .timeout(Duration.ofSeconds(timeoutSec)).header("Accept", "application/json").GET().build();
            HttpResponse<byte[]> res = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            r.status = res.statusCode();
            r.body = new String(res.body(), StandardCharsets.UTF_8);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            r.error = "중단됨";
        } catch (Exception e) {
            Throwable t = e;
            while (t.getCause() != null && t.getCause() != t) t = t.getCause();
            r.error = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        r.ms = System.currentTimeMillis() - t0;
        return r;
    }

    // ------------------------------------------------------------ 설정 파일 (간단한 YAML 읽기)
    /** 프로젝트 폴더의 src/main/resources 에서 먼저 찾고, 없으면 실행 경로(classpath)에서 찾음 */
    private void loadYaml(String name) {
        String text = null;
        Path p = Paths.get("src", "main", "resources", name);
        try {
            if (Files.exists(p)) text = Files.readString(p, StandardCharsets.UTF_8);
            else {
                try (InputStream in = PublicDataDiagnostic.class.getResourceAsStream("/" + name)) {
                    if (in != null) text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        } catch (IOException e) {
            out("   [경고] " + name + " 읽기 실패: " + e.getMessage());
        }
        if (text == null) return;
        Map<String, String> flat = parseYaml(text);
        conf.putAll(flat);
    }

    static Map<String, String> parseYaml(String text) {
        Map<String, String> map = new LinkedHashMap<>();
        List<int[]> indentStack = new ArrayList<>();
        List<String> keyStack = new ArrayList<>();
        for (String raw : text.split("\\r?\\n")) {
            String line = stripComment(raw);
            if (line.isBlank() || line.trim().startsWith("- ") || line.trim().equals("---")) continue;
            int indent = line.length() - line.stripLeading().length();
            String t = line.trim();
            int colon = t.indexOf(':');
            if (colon <= 0) continue;
            String key = t.substring(0, colon).trim();
            String val = t.substring(colon + 1).trim();
            while (!indentStack.isEmpty() && indentStack.get(indentStack.size() - 1)[0] >= indent) {
                indentStack.remove(indentStack.size() - 1);
                keyStack.remove(keyStack.size() - 1);
            }
            String full = keyStack.isEmpty() ? key : String.join(".", keyStack) + "." + key;
            if (val.isEmpty()) {
                indentStack.add(new int[]{indent});
                keyStack.add(key);
            } else {
                map.put(full, unquote(val));
            }
        }
        return map;
    }

    private static String stripComment(String s) {
        boolean sq = false, dq = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\'' && !dq) sq = !sq;
            else if (ch == '"' && !sq) dq = !dq;
            else if (ch == '#' && !sq && !dq && (i == 0 || Character.isWhitespace(s.charAt(i - 1)))) return s.substring(0, i);
        }
        return s;
    }

    private static String unquote(String v) {
        if (v.length() >= 2 && ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'")))) {
            return v.substring(1, v.length() - 1);
        }
        return v;
    }

    private String resolve(String v) {
        if (v == null || !v.contains("${")) return v;
        Matcher m = Pattern.compile("\\$\\{([^}:]+)(?::([^}]*))?}").matcher(v);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String rep = conf.getOrDefault(m.group(1), System.getenv().getOrDefault(m.group(1), m.group(2) == null ? "" : m.group(2)));
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 프로젝트 폴더의 .env (docker compose 와 같은 값) - 앱(application.yml)도 같은 파일을 읽음 */
    private void loadDotEnv() {
        Path p = Paths.get(".env");
        if (!Files.exists(p)) return;
        try {
            for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("#") || !t.contains("=")) continue;
                int i = t.indexOf('=');
                conf.put(t.substring(0, i).trim(), unquote(t.substring(i + 1).trim()));
            }
            dotEnvLoaded = true;
        } catch (IOException e) {
            out("   [경고] .env 읽기 실패: " + e.getMessage());
        }
    }

    private boolean dotEnvLoaded;

    private String credentialSource() {
        if ("docker".equals(profile)) {
            return dotEnvLoaded && conf.containsKey("PNC_DB_PASSWORD") ? ".env 의 PNC_DB_USER / PNC_DB_PASSWORD"
                    : ".env 없음 → 기본값(pnc / pncpass), docker-compose.yml 기본값과 같음";
        }
        if ("mysql".equals(profile)) return "pnc-secret.yml 의 pnc-db.username / pnc-db.password";
        return "application-" + profile + ".yml";
    }

    // ------------------------------------------------------------ 도우미
    private String standardUrl() {
        return conf.getOrDefault("pnc.public-data.parking-url", "https://api.data.go.kr/openapi/tn_pubr_prkplce_info_api");
    }

    static String normalizeKey(String key) {
        String k = key == null ? "" : key.trim();
        if (k.length() >= 2 && k.startsWith("\"") && k.endsWith("\"")) k = k.substring(1, k.length() - 1).trim();
        if (k.contains("%")) {
            try { return URLDecoder.decode(k, StandardCharsets.UTF_8); } catch (IllegalArgumentException ignore) { return k; }
        }
        return k;
    }

    static String mask(String k) {
        if (k.length() <= 10) return "****";
        return k.substring(0, 4) + "…" + k.substring(k.length() - 4);
    }

    private static boolean validCoord(String lat, String lng) {
        try {
            double a = Double.parseDouble(lat.trim()), b = Double.parseDouble(lng.trim());
            return a >= 33 && a <= 39 && b >= 124 && b <= 132;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static Path h2File(String url) {
        String spec = url.substring("jdbc:h2:file:".length());
        int semi = spec.indexOf(';');
        String p = semi < 0 ? spec : spec.substring(0, semi);
        if (p.startsWith("~")) p = System.getProperty("user.home") + p.substring(1);
        return Paths.get(p + ".mv.db").toAbsolutePath().normalize();
    }

    private static long fileSizeKb(Path p) {
        try { return Files.size(p) / 1024; } catch (IOException e) { return -1; }
    }

    private static boolean tableExists(DatabaseMetaData md, String name) throws SQLException {
        for (String n : new String[]{name, name.toUpperCase(Locale.ROOT)}) {
            try (ResultSet rs = md.getTables(null, null, n, new String[]{"TABLE", "BASE TABLE"})) {
                if (rs.next()) return true;
            }
        }
        return false;
    }

    private static long scalar(Statement st, String sql) {
        try (ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0;
        } catch (SQLException e) {
            return -1;
        }
    }

    private static String regionTop(Statement st) {
        Map<String, Integer> m = new TreeMap<>();
        try (ResultSet rs = st.executeQuery("SELECT address FROM parking_lot WHERE source = 'PUBLIC_DATA'")) {
            while (rs.next()) {
                String a = rs.getString(1);
                String r = a == null || a.isBlank() ? "(주소 없음)" : a.trim().split("\\s+")[0];
                m.merge(r, 1, Integer::sum);
            }
        } catch (SQLException e) {
            return "조회 실패: " + e.getMessage();
        }
        return m.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(10)
                .map(e -> e.getKey() + " " + fmt(e.getValue())).reduce((x, y) -> x + ", " + y).orElse("-");
    }

    private Check find(String prefix) {
        return checks.stream().filter(c -> c.title.startsWith(prefix)).findFirst().orElse(null);
    }

    private static String find(String s, String regex) {
        Matcher m = Pattern.compile(regex).matcher(s);
        return m.find() ? m.group(1) : null;
    }

    private static int count(String s, String needle) {
        int n = 0, i = 0;
        while ((i = s.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }

    private static String snippet(String s) {
        String one = s.replaceAll("\\s+", " ").trim();
        return one.length() > 240 ? one.substring(0, 240) + "…" : one;
    }

    private static String firstLine(String s) {
        int i = s.indexOf('\n');
        return i < 0 ? s : s.substring(0, i);
    }

    private static String fmt(long n) { return String.format(Locale.KOREA, "%,d", n); }

    private static String pct(double r) { return String.format(Locale.ROOT, "%.1f%%", r * 100); }

    private interface Body { void run(Check c) throws Exception; }

    private void step(String title, Body body) {
        Check c = new Check(title);
        checks.add(c);
        out("");
        out("▶ " + title);
        try {
            body.run(c);
        } catch (Exception e) {
            c.state(State.FAIL).line("진단 중 오류: " + e);
        }
        print(c);
    }

    private void skip(String title, String why) {
        Check c = new Check(title).state(State.SKIP).line(why);
        checks.add(c);
        out("");
        out("▶ " + title);
        print(c);
    }

    private void print(Check c) {
        String tag = switch (c.state) {
            case OK -> "[정상]";
            case WARN -> "[주의]";
            case FAIL -> "[실패]";
            case SKIP -> "[생략]";
        };
        out("  " + tag);
        for (String l : c.lines) out("   - " + l);
        for (String f : c.fixes) out("   → 조치: " + f);
    }

    private void out(String s) {
        System.out.println(s);
        report.append(s).append(System.lineSeparator());
    }

    private void saveReport() {
        try {
            Path dir = Paths.get("diagnostics");
            Files.createDirectories(dir);
            Path f = dir.resolve("public-data-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".txt");
            String text = report.toString();
            if (!serviceKey.isEmpty()) text = text.replace(serviceKey, mask(serviceKey));   // 혹시 모를 키 노출 방지
            Files.writeString(f, text, StandardCharsets.UTF_8);
            System.out.println();
            System.out.println(" 보고서 저장: " + f.toAbsolutePath() + " (서비스 키는 가려져 있습니다)");
        } catch (IOException e) {
            System.out.println(" 보고서 저장 실패: " + e.getMessage());
        }
    }
}
