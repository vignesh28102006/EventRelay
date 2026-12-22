package dev.relay;

import java.util.*;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name="relay.mode",havingValue="api")
class Router {
    private static final String TOPIC="relay-events";
    private final JdbcTemplate db;
    private final KafkaTemplate<String,String> kafka;

    Router(JdbcTemplate db,KafkaTemplate<String,String> kafka) {
        this.db=db;
        this.kafka=kafka;
    }
    @Bean NewTopic eventsTopic() { return TopicBuilder.name(TOPIC).partitions(6).replicas(1).build(); }

    // Publishing may repeat if this process exits between the broker ack and SQL update.
    @Scheduled(fixedDelay=100)
    public void dispatch() throws Exception {
        var ids=db.queryForList("""
            select event_id from outbox where sent is null
            or (routed is null and sent < now()-interval '30 seconds') limit 250
            """,UUID.class);
        var acks=ids.stream().map(id->kafka.send(TOPIC,id.toString(),id.toString())).toList();
        for(int i=0;i<ids.size();i++) {
            acks.get(i).get(5,TimeUnit.SECONDS);
            db.update("update outbox set sent=now() where event_id=?",ids.get(i));
        }
    }

    @KafkaListener(topics=TOPIC,concurrency="3")
    @Transactional
    public void route(String key) {
        UUID id=UUID.fromString(key);
        db.update("""
            insert into delivery(event_id,subscriber)
            select id,'analytics' from events where id=?
            union all select id,'email' from events where id=? and topic='invoice.paid'
            on conflict(event_id,subscriber) do nothing
            """,id,id);
        db.update("update outbox set routed=now() where event_id=?",id);
    }
}
