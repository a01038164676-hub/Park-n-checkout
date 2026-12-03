package com.pnc.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * application.yml / pnc-secret.yml 의 pnc.* 설정을 담는 클래스.
 */
@ConfigurationProperties(prefix = "pnc")
public class PncProperties {

    private String baseUrl = "http://localhost:8080";
    private Jwt jwt = new Jwt();
    private Sms sms = new Sms();
    private Reservation reservation = new Reservation();
    private Discount discount = new Discount();
    private Naver naver = new Naver();
    private Toss toss = new Toss();
    private Gemini gemini = new Gemini();
    private PublicData publicData = new PublicData();
    private Kotsa kotsa = new Kotsa();
    private Mail mail = new Mail();
    private MapConfig map = new MapConfig();
    private Google google = new Google();
    private Ui ui = new Ui();
    private NaverSearch naverSearch = new NaverSearch();

    public static class Jwt {
        private String secret = "pnc-local-dev-jwt-secret-key-please-change-0123456789-abcdef";
        private long accessTokenMinutes = 60;
        private long refreshTokenDays = 14;

        public String getSecret() { return secret; }
        public void setSecret(String secret) { this.secret = secret; }
        public long getAccessTokenMinutes() { return accessTokenMinutes; }
        public void setAccessTokenMinutes(long accessTokenMinutes) { this.accessTokenMinutes = accessTokenMinutes; }
        public long getRefreshTokenDays() { return refreshTokenDays; }
        public void setRefreshTokenDays(long refreshTokenDays) { this.refreshTokenDays = refreshTokenDays; }
    }

    public static class Sms {
        private boolean devMode = true;
        private long codeValidMinutes = 5;

        public boolean isDevMode() { return devMode; }
        public void setDevMode(boolean devMode) { this.devMode = devMode; }
        public long getCodeValidMinutes() { return codeValidMinutes; }
        public void setCodeValidMinutes(long codeValidMinutes) { this.codeValidMinutes = codeValidMinutes; }
    }

    public static class Reservation {
        private long graceMinutes = 10;
        private double reservableRatio = 0.2;
        /**
         * 초과 요금 "대체" 기준 - 공공데이터에 추가단위시간/요금이 없는 주차장에만 사용.
         * 단위 금액이 0 이하(기본)면 그 주차장 1시간 요금에 비례 (예: 시간당 3,000원 -> 5분당 250원)
         */
        private int overtimeUnitMinutes = 5;
        private int overtimeUnitFee = 0;
        /** 이용 종료 후 이 시간이 지나면 '과거 예약'으로 이동 */
        private long historyAfterHours = 6;

        public long getGraceMinutes() { return graceMinutes; }
        public void setGraceMinutes(long graceMinutes) { this.graceMinutes = graceMinutes; }
        public double getReservableRatio() { return reservableRatio; }
        public void setReservableRatio(double reservableRatio) { this.reservableRatio = reservableRatio; }
        public int getOvertimeUnitMinutes() { return overtimeUnitMinutes; }
        public void setOvertimeUnitMinutes(int overtimeUnitMinutes) { this.overtimeUnitMinutes = overtimeUnitMinutes; }
        public int getOvertimeUnitFee() { return overtimeUnitFee; }
        public void setOvertimeUnitFee(int overtimeUnitFee) { this.overtimeUnitFee = overtimeUnitFee; }
        public long getHistoryAfterHours() { return historyAfterHours; }
        public void setHistoryAfterHours(long historyAfterHours) { this.historyAfterHours = historyAfterHours; }
    }

    public static class Discount {
        private int maxRate = 70;

        public int getMaxRate() { return maxRate; }
        public void setMaxRate(int maxRate) { this.maxRate = maxRate; }
    }

    public static class Naver {
        private String clientId = "";
        private String clientSecret = "";
        private String geocodeUrl = "https://maps.apigw.ntruss.com/map-geocode/v2/geocode";
        /** 지도 스크립트 인증 파라미터: 신규(Maps) 키 = ncpKeyId, 예전(AI·NAVER API) 키 = ncpClientId */
        private String mapKeyParam = "ncpKeyId";

        public String getClientId() { return clientId; }
        public void setClientId(String clientId) { this.clientId = clientId; }
        public String getClientSecret() { return clientSecret; }
        public void setClientSecret(String clientSecret) { this.clientSecret = clientSecret; }
        public String getGeocodeUrl() { return geocodeUrl; }
        public void setGeocodeUrl(String geocodeUrl) { this.geocodeUrl = geocodeUrl; }
        public String getMapKeyParam() { return mapKeyParam; }
        public void setMapKeyParam(String mapKeyParam) { this.mapKeyParam = mapKeyParam; }
    }

    public static class Toss {
        private String apiUrl = "https://api.tosspayments.com";
        private String clientKey = "";
        private String secretKey = "";
        private String securityKey = "";
        private String widgetClientKey = "";
        private String widgetSecretKey = "";

        public String getApiUrl() { return apiUrl; }
        public void setApiUrl(String apiUrl) { this.apiUrl = apiUrl; }
        public String getClientKey() { return clientKey; }
        public void setClientKey(String clientKey) { this.clientKey = clientKey; }
        public String getSecretKey() { return secretKey; }
        public void setSecretKey(String secretKey) { this.secretKey = secretKey; }
        public String getSecurityKey() { return securityKey; }
        public void setSecurityKey(String securityKey) { this.securityKey = securityKey; }
        public String getWidgetClientKey() { return widgetClientKey; }
        public void setWidgetClientKey(String widgetClientKey) { this.widgetClientKey = widgetClientKey; }
        public String getWidgetSecretKey() { return widgetSecretKey; }
        public void setWidgetSecretKey(String widgetSecretKey) { this.widgetSecretKey = widgetSecretKey; }
    }

    public static class Gemini {
        private String baseUrl = "https://generativelanguage.googleapis.com";
        private String apiKey = "";
        private String model = "gemini-3.5-flash";
        private String fallbackModel = "gemini-3.6-flash";
        private int timeoutMs = 15000;

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public String getFallbackModel() { return fallbackModel; }
        public void setFallbackModel(String fallbackModel) { this.fallbackModel = fallbackModel; }
        public int getTimeoutMs() { return timeoutMs; }
        public void setTimeoutMs(int timeoutMs) { this.timeoutMs = timeoutMs; }
    }

    public static class PublicData {
        private String parkingUrl = "https://api.data.go.kr/openapi/tn_pubr_prkplce_info_api";
        private String serviceKey = "";
        private boolean syncOnStartup = true;
        private int syncMaxPages = 50;
        private int rowsPerPage = 1000;
        /** 마지막으로 끝까지 성공한 동기화가 이 일수보다 오래되면 시작 시 다시 받음 (0 이하면 다시 받지 않음) */
        private int resyncDays = 30;

        public int getResyncDays() { return resyncDays; }
        public void setResyncDays(int resyncDays) { this.resyncDays = resyncDays; }

        public String getParkingUrl() { return parkingUrl; }
        public void setParkingUrl(String parkingUrl) { this.parkingUrl = parkingUrl; }
        public String getServiceKey() { return serviceKey; }
        public void setServiceKey(String serviceKey) { this.serviceKey = serviceKey; }
        public boolean isSyncOnStartup() { return syncOnStartup; }
        public void setSyncOnStartup(boolean syncOnStartup) { this.syncOnStartup = syncOnStartup; }
        public int getSyncMaxPages() { return syncMaxPages; }
        public void setSyncMaxPages(int syncMaxPages) { this.syncMaxPages = syncMaxPages; }
        public int getRowsPerPage() { return rowsPerPage; }
        public void setRowsPerPage(int rowsPerPage) { this.rowsPerPage = rowsPerPage; }
    }

    public static class Kotsa {
        private String baseUrl = "https://apis.data.go.kr/B553881/Parking_v1";
        private String facilityPath = "/PrkSttusInfo";
        private String realtimePath = "/PrkRealtimeInfo";
        private long realtimeCacheSeconds = 60;
        private String defaultSidoCd = "11";

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public String getFacilityPath() { return facilityPath; }
        public void setFacilityPath(String facilityPath) { this.facilityPath = facilityPath; }
        public String getRealtimePath() { return realtimePath; }
        public void setRealtimePath(String realtimePath) { this.realtimePath = realtimePath; }
        public long getRealtimeCacheSeconds() { return realtimeCacheSeconds; }
        public void setRealtimeCacheSeconds(long realtimeCacheSeconds) { this.realtimeCacheSeconds = realtimeCacheSeconds; }
        public String getDefaultSidoCd() { return defaultSidoCd; }
        public void setDefaultSidoCd(String defaultSidoCd) { this.defaultSidoCd = defaultSidoCd; }
    }


    /** 이메일 인증코드 발송 (아이디/비밀번호 찾기). spring.mail.* 이 없으면 개발 모드로 화면에 코드 표시 */
    public static class Mail {
        private boolean devMode = true;
        private String from = "";
        private long codeValidMinutes = 5;

        public boolean isDevMode() { return devMode; }
        public void setDevMode(boolean devMode) { this.devMode = devMode; }
        public String getFrom() { return from; }
        public void setFrom(String from) { this.from = from; }
        public long getCodeValidMinutes() { return codeValidMinutes; }
        public void setCodeValidMinutes(long codeValidMinutes) { this.codeValidMinutes = codeValidMinutes; }
    }

    /** 메인 지도 제공자: naver(기본) 또는 google */
    public static class MapConfig {
        private String provider = "naver";

        public String getProvider() { return provider; }
        public void setProvider(String provider) { this.provider = provider; }
    }

    /**
     * 네이버 검색 API - 지역 검색 (장소 이름 -> 좌표).
     * 2026-07-31 부터 신규 키는 네이버 클라우드 콘솔의 NAVER API HUB 에서만 발급됩니다
     * (Services > Application Services > NAVER API HUB > 이용 신청 > Application 등록에서 '검색 > 지역' 선택).
     * 지도(Maps) Application 키와는 다른 키입니다. 비어 있으면 이 단계는 건너뜁니다.
     * 예전 개발자센터 키(2027-06-30 까지 동작)를 쓰려면 local-url 을 https://openapi.naver.com/v1/search/local.json 으로.
     */
    public static class NaverSearch {
        private String clientId = "";
        private String clientSecret = "";
        private String localUrl = "https://naverapihub.apigw.ntruss.com/search/v1/local";

        public boolean isConfigured() {
            return clientId != null && !clientId.isBlank() && clientSecret != null && !clientSecret.isBlank();
        }
        public String getClientId() { return clientId; }
        public void setClientId(String clientId) { this.clientId = clientId; }
        public String getClientSecret() { return clientSecret; }
        public void setClientSecret(String clientSecret) { this.clientSecret = clientSecret; }
        public String getLocalUrl() { return localUrl; }
        public void setLocalUrl(String localUrl) { this.localUrl = localUrl; }
    }

    /** 화면 표시 옵션 */
    public static class Ui {
        /** AI 검색 분석 안내(키워드 · ①②③ 단계) 박스와 검색 결과 설명 줄(개수 · 1km · AI 추천 기준)을 보여 줄지. 배포 버전은 false(숨김), 개발 중 확인용으로만 true */
        private boolean showAiNote = false;

        public boolean isShowAiNote() { return showAiNote; }
        public void setShowAiNote(boolean showAiNote) { this.showAiNote = showAiNote; }
    }

    /** Google Maps JavaScript API (map.provider=google 일 때 사용) */
    public static class Google {
        private String mapsKey = "";

        public String getMapsKey() { return mapsKey; }
        public void setMapsKey(String mapsKey) { this.mapsKey = mapsKey; }
    }

    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public Jwt getJwt() { return jwt; }
    public void setJwt(Jwt jwt) { this.jwt = jwt; }
    public Sms getSms() { return sms; }
    public void setSms(Sms sms) { this.sms = sms; }
    public Reservation getReservation() { return reservation; }
    public void setReservation(Reservation reservation) { this.reservation = reservation; }
    public Discount getDiscount() { return discount; }
    public void setDiscount(Discount discount) { this.discount = discount; }
    public Naver getNaver() { return naver; }
    public void setNaver(Naver naver) { this.naver = naver; }
    public Toss getToss() { return toss; }
    public void setToss(Toss toss) { this.toss = toss; }
    public Gemini getGemini() { return gemini; }
    public void setGemini(Gemini gemini) { this.gemini = gemini; }
    public PublicData getPublicData() { return publicData; }
    public void setPublicData(PublicData publicData) { this.publicData = publicData; }
    public Kotsa getKotsa() { return kotsa; }
    public void setKotsa(Kotsa kotsa) { this.kotsa = kotsa; }
    public Mail getMail() { return mail; }
    public void setMail(Mail mail) { this.mail = mail; }
    public MapConfig getMap() { return map; }
    public void setMap(MapConfig map) { this.map = map; }
    public Google getGoogle() { return google; }

    public Ui getUi() { return ui; }

    public NaverSearch getNaverSearch() { return naverSearch; }
    public void setNaverSearch(NaverSearch naverSearch) { this.naverSearch = naverSearch; }
    public void setUi(Ui ui) { this.ui = ui; }
    public void setGoogle(Google google) { this.google = google; }
}
