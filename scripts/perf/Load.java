import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 로그인한 사용자 여럿의 부하. perf.sh up 과 sessions.mjs 뒤에 실행한다.
 *
 * <pre>
 * java scripts/perf/Load.java --concurrency 50 --seconds 60 [--warmup 20] [--think-ms 0] [--base http://localhost:8081]
 *                             [--sessions build/perf/sessions.tsv] --path /api/v1/me [--path ...]
 * java scripts/perf/Load.java --self-test      백분위수 계산만 확인한다
 * </pre>
 *
 * 동시 수만큼의 가상 스레드가 저마다 사용자 하나의 쿠키로 --path를 차례로 되풀이한다. 앞 응답을 다 받은 뒤 평균 think-ms(0부터 두 배까지 고르게)를 쉬고 다음을 보내므로
 * 서버가 느려지면 보내는 수도 준다(응답 시간과 함께 초당 수를 읽는다). 경로에는 {complex}, {area}, {listing}, {photo}를 쓸 수 있다.
 * 사진이 있는 사용자는 첫 사람뿐이라 {photo}가 있으면 모두 그 사람의 쿠키를 쓴다.
 * 예열의 응답은 세지 않는다. 오류는 200이 아닌 상태와 예외다. 출력: 경로마다와 전체의 수, 초당 수, 중앙값, 95%, 99%, 최대, 오류, 바이트.
 * 만드는 것과 지우는 것: 없음(표준 출력만).
 */
public class Load {

    record User(String cookie, String complex, String area, String listing, String[] photos) {
    }

    record Sample(int path, long nanos, int status, int bytes) {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--self-test")) {
            selfTest();
            return;
        }
        int concurrency = 0;
        int seconds = 0;
        int warmup = 20;
        long think = 0;
        String base = "http://localhost:8081";
        String sessions = "build/perf/sessions.tsv";
        List<String> paths = new ArrayList<>();
        for (int i = 0; i < args.length; i += 2) {
            if (i + 1 == args.length) {
                throw new IllegalArgumentException("값이 없습니다: " + args[i]);
            }
            String value = args[i + 1];
            switch (args[i]) {
                case "--concurrency" -> concurrency = Integer.parseInt(value);
                case "--seconds" -> seconds = Integer.parseInt(value);
                case "--warmup" -> warmup = Integer.parseInt(value);
                case "--think-ms" -> think = Long.parseLong(value);
                case "--base" -> base = value;
                case "--sessions" -> sessions = value;
                case "--path" -> paths.add(value);
                default -> throw new IllegalArgumentException("모르는 선택: " + args[i]);
            }
        }
        if (concurrency < 1 || seconds < 1 || paths.isEmpty()) {
            throw new IllegalArgumentException("--concurrency, --seconds, --path가 필요합니다");
        }
        List<User> users = Files.readAllLines(Path.of(sessions)).stream().map(line -> line.split("\t", -1))
                .map(c -> new User(c[0], c[1], c[2], c[3], c[4].isEmpty() ? new String[0] : c[4].split(","))).toList();
        boolean photo = paths.stream().anyMatch(path -> path.contains("{photo}"));
        if (photo && users.getFirst().photos().length == 0) {
            throw new IllegalArgumentException("사진이 없습니다. sessions.mjs에 --photos를 주세요");
        }
        if (!photo && users.size() < concurrency) {
            System.err.println("사용자가 동시 수보다 적어 여러 스레드가 같은 세션을 씁니다: " + users.size());
        }

        long from = System.nanoTime() + warmup * 1_000_000_000L;
        long until = from + seconds * 1_000_000_000L;
        List<List<Sample>> samples = new ArrayList<>();
        List<Future<?>> running = new ArrayList<>();
        try (HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5)).build();
                var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < concurrency; i++) {
                List<Sample> own = new ArrayList<>();
                samples.add(own);
                User user = users.get(photo ? 0 : i % users.size());
                int start = i;
                String target = base;
                long pause = think;
                running.add(threads.submit(() -> {
                    run(http, target, paths, user, start, pause, from, until, own);
                    return null;
                }));
            }
            // 스레드 안의 오류(틀린 경로 등)를 삼키지 않는다
            for (Future<?> thread : running) {
                thread.get();
            }
        }
        report(paths, samples.stream().flatMap(List::stream).toList(), concurrency, seconds, think);
    }

    private static void run(HttpClient http, String base, List<String> paths, User user, int start, long think, long from,
            long until, List<Sample> samples) throws InterruptedException {
        if (think > 0) {
            // 모두가 한꺼번에 시작하지 않게 흩는다
            Thread.sleep((long) (Math.random() * think));
        }
        for (int n = start; System.nanoTime() < until; n++) {
            int path = n % paths.size();
            String url = base + paths.get(path).replace("{complex}", user.complex()).replace("{area}", user.area())
                    .replace("{listing}", user.listing())
                    .replace("{photo}", user.photos().length == 0 ? "" : user.photos()[n % user.photos().length]);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                    .header("Cookie", "__Host-Http-session=" + user.cookie()).build();
            long sent = System.nanoTime();
            int status = 0;
            int bytes = 0;
            try {
                HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
                status = response.statusCode();
                bytes = response.body().length;
            } catch (java.io.IOException e) {
                // 상태 0으로 센다. 연결이 거절되면 쉬지 않고 돌지 않게 잠깐 기다린다
                Thread.sleep(100);
            }
            long done = System.nanoTime();
            // 구간이 끝난 뒤 온 느린 응답을 빼면 느린 것이 가려지므로, 보낸 때가 구간 안이면 센다
            if (sent >= from && sent < until) {
                samples.add(new Sample(path, done - sent, status, bytes));
            }
            if (think > 0) {
                // 쉬는 시간이 같으면 한 번 몰린 요청이 계속 함께 움직여 응답 시간이 부풀려진다
                Thread.sleep((long) (Math.random() * 2 * think));
            }
        }
    }

    private static void report(List<String> paths, List<Sample> all, int concurrency, int seconds, long think) {
        System.out.printf("동시 %d, 측정 %d초, 쉬는 시간 평균 %dms%n", concurrency, seconds, think);
        System.out.println("요청\t초당\t중앙값ms\t95%ms\t99%ms\t최대ms\t오류\t평균바이트\t경로");
        for (int i = 0; i < paths.size(); i++) {
            int path = i;
            line(all.stream().filter(sample -> sample.path() == path).toList(), seconds, paths.get(i));
        }
        if (paths.size() > 1) {
            line(all, seconds, "전체");
        }
        Map<Integer, Integer> statuses = new TreeMap<>();
        all.forEach(sample -> statuses.merge(sample.status(), 1, Integer::sum));
        System.out.println("상태별 수(0은 예외나 시간 초과): " + statuses);
    }

    private static void line(List<Sample> samples, int seconds, String name) {
        if (samples.isEmpty()) {
            System.out.println("0\t\t\t\t\t\t\t\t" + name);
            return;
        }
        long[] nanos = samples.stream().mapToLong(Sample::nanos).sorted().toArray();
        System.out.printf("%d\t%.1f\t%.1f\t%.1f\t%.1f\t%.1f\t%d\t%d\t%s%n", nanos.length, nanos.length / (double) seconds,
                percentile(nanos, 50) / 1e6, percentile(nanos, 95) / 1e6, percentile(nanos, 99) / 1e6, nanos[nanos.length - 1] / 1e6,
                samples.stream().filter(sample -> sample.status() != 200).count(),
                (long) samples.stream().mapToInt(Sample::bytes).average().orElse(0), name);
    }

    /** 가까운 순위: 값의 p% 이상이 이 값 이하인 가장 작은 값. */
    static long percentile(long[] sorted, int p) {
        return sorted[Math.max(0, (int) Math.ceil(sorted.length * p / 100.0) - 1)];
    }

    private static void selfTest() {
        long[] hundred = new long[100];
        Arrays.setAll(hundred, i -> i + 1);
        long[][] cases = {{percentile(hundred, 50), 50}, {percentile(hundred, 95), 95}, {percentile(hundred, 99), 99},
                {percentile(new long[] {7}, 50), 7}, {percentile(new long[] {1, 2, 3}, 95), 3}};
        for (long[] c : cases) {
            if (c[0] != c[1]) {
                throw new AssertionError(c[1] + "이 아니라 " + c[0]);
            }
        }
        System.out.println("통과");
    }
}
