package dev.relay;

import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="relay.mode",havingValue="worker")
class Worker {
    private static final DefaultRedisScript<Long> BUCKET=new DefaultRedisScript<>("""
        local t=redis.call('TIME')
        local now=t[1]*1000+math.floor(t[2]/1000)
        local rate=tonumber(ARGV[1])
        local b=redis.call('HMGET',KEYS[1],'tokens','stamp')
        local remaining=tonumber(b[1]) or rate
        local last=tonumber(b[2]) or now
        local tokens=math.min(rate,remaining+math.max(0,now-last)*rate/1000)
        local ok=0
        if tokens>=1 then tokens=tokens-1 ok=1 end
        redis.call('HSET',KEYS[1],'tokens',tokens,'stamp',now)
        redis.call('EXPIRE',KEYS[1],5)
        return ok
        """,Long.class);

    private final Jobs jobs;
    private final StringRedisTemplate redis;
    private final MeterRegistry metrics;
    private final ScheduledExecutorService pool=Executors.newScheduledThreadPool(8);
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1))
        .followRedirects(HttpClient.Redirect.NEVER).build();
    private final URI base;
    private final String secret;
    private final int timeout,rate;

    Worker(Jobs jobs,StringRedisTemplate redis,MeterRegistry metrics,
           @Value("${relay.destination}") String url,@Value("${SIGNING_KEY}") String secret,
           @Value("${relay.timeout}") int timeout,@Value("${relay.rate}") int rate,
           @Value("${relay.lease}") int lease) {
        this.jobs=jobs;
        this.redis=redis;
        this.metrics=metrics;
        this.base=destination(url);
        if (secret.length()<32 || timeout<100 || timeout+1000>=lease*1000 || rate<1)
            throw new IllegalArgumentException("Check signing key, rate and request/lease timeouts");
        this.secret=secret;
        this.timeout=timeout;
        this.rate=rate;
    }

    static URI destination(String url) {
        URI uri=URI.create(url);
        if (!url.equals("http://receiver:8000") &&
            (!"https".equals(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null
            || !uri.getPath().isEmpty() || uri.getQuery()!=null || uri.getFragment()!=null))
            throw new IllegalArgumentException("Expected a trusted HTTPS origin or the demo receiver");
        return uri;
    }

    static String sign(String key,String message) throws java.security.GeneralSecurityException {
        Mac mac=Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
    }

    @PostConstruct void start() {
        for(int i=0;i<8;i++) pool.scheduleWithFixedDelay(this::step,0,15,TimeUnit.MILLISECONDS);
    }
    @PreDestroy void stop() { pool.shutdownNow(); }

    private void step() {
        try {
            var next=jobs.claim();
            if (next.isEmpty()) return;
            var job=next.get();
            if (!Long.valueOf(1).equals(redis.execute(BUCKET,List.of("bucket:"+job.subscriber()),""+rate))) {
                jobs.defer(job);
                metrics.counter("relay.throttled").increment();
                return;
            }
            long start=System.nanoTime();
            String ts=Long.toString(Instant.now().getEpochSecond());
            String signature=sign(secret,ts+"."+job.id()+"."+job.subscriber()+"."+job.body());
            var request=HttpRequest.newBuilder(base.resolve("/"+job.subscriber()))
                .timeout(Duration.ofMillis(timeout)).header("Content-Type","application/json")
                .header("X-Delivery-Id",job.id().toString()).header("X-Timestamp",ts)
                .header("X-Signature",signature).POST(HttpRequest.BodyPublishers.ofString(job.body())).build();
            int code;
            try { code=http.send(request,HttpResponse.BodyHandlers.discarding()).statusCode(); }
            catch(java.io.IOException e) { code=0; }
            long elapsed=System.nanoTime()-start;
            String result=jobs.settle(job,code,TimeUnit.NANOSECONDS.toMillis(elapsed));
            metrics.timer("relay.delivery","subscriber",job.subscriber(),"result",result)
                .record(elapsed,TimeUnit.NANOSECONDS);
        } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
        catch(Exception e) {
            org.slf4j.LoggerFactory.getLogger(Worker.class).warn("Worker cycle failed, lease will expire",e);
        }
    }
}
