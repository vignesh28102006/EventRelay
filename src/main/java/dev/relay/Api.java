package dev.relay;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api")
@ConditionalOnProperty(name="relay.mode",havingValue="api")
class Api {
    private final JdbcTemplate db;
    Api(JdbcTemplate db) { this.db=db; }

    record Event(@NotNull UUID id,@NotNull @Pattern(regexp="invoice\\.(issued|paid)") String topic,
                 @NotNull ObjectNode payload) {}

    @PostMapping("/events")
    @Transactional
    public Map<String,Object> publish(@Valid @RequestBody Event e) {
        String body=e.payload.toString();
        if (body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>16384)
            throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        int inserted=db.update("insert into events(id,topic,payload) values(?,?,?::jsonb) on conflict do nothing",
            e.id,e.topic,body);
        if (inserted==1) db.update("insert into outbox(event_id) values(?)",e.id);
        else if (!db.queryForObject("select topic=? and payload=?::jsonb from events where id=?",
            Boolean.class,e.topic,body,e.id)) throw new ResponseStatusException(CONFLICT);
        return Map.of("id",e.id,"accepted",inserted==1);
    }

    @GetMapping("/overview")
    public Map<String,Object> overview(CsrfToken csrf) {
        return Map.of("token",csrf.getToken(),
            "events",db.queryForObject("select count(*) from events",Long.class),
            "pending",db.queryForObject("select count(*) from outbox where routed is null",Long.class),
            "counts",db.queryForList("select state,count(*) as total from delivery group by state"),
            "recent",db.queryForList("""
                select d.id,d.event_id,d.subscriber,d.state,d.attempts,d.replays,d.updated,e.topic
                from delivery d join events e on e.id=d.event_id order by d.updated desc limit 40
                """));
    }

    @GetMapping("/events/{id}")
    public List<Map<String,Object>> jobs(@PathVariable UUID id) {
        return db.queryForList("select * from delivery where event_id=? order by subscriber",id);
    }

    @GetMapping("/dead")
    public List<Map<String,Object>> dead() {
        return db.queryForList("select * from delivery where state='DEAD' order by updated limit 100");
    }

    @GetMapping("/deliveries/{id}")
    public List<Map<String,Object>> trace(@PathVariable UUID id) {
        return db.queryForList("select * from history where delivery_id=? order by id",id);
    }

    @PostMapping("/deliveries/{id}/replay")
    @Transactional
    public void replay(@PathVariable UUID id) {
        if (db.update("""
            update delivery set state='READY',due=now(),updated=now(),attempts=0,replays=replays+1
            where id=? and state='DEAD'
            """,id)!=1) throw new ResponseStatusException(CONFLICT);
        db.update("insert into history(delivery_id,worker,outcome,elapsed_ms) values(?,'operator','REPLAY',0)",id);
    }
}
