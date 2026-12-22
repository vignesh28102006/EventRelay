package dev.relay;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class Jobs {
    record Job(UUID id, UUID lease, String subscriber, String body, int attempts, boolean recovered) {}
    private final JdbcTemplate db;
    private final int leaseSeconds;
    private final String worker=System.getenv().getOrDefault("HOSTNAME",UUID.randomUUID().toString());

    Jobs(JdbcTemplate db,@Value("${relay.lease}") int seconds) {
        this.db=db;
        this.leaseSeconds=seconds;
    }

    @Transactional
    public Optional<Job> claim() {
        var jobs=db.query("""
            with candidate as (
                select id,state from delivery
                where state in ('READY','RETRY','SENDING') and due<=now()
                order by due,id limit 1 for update skip locked
            )
            update delivery d set state='SENDING',lease=gen_random_uuid(),
                due=now()+? * interval '1 second',updated=now()
            from candidate c,events e where d.id=c.id and e.id=d.event_id
            returning d.id,d.lease,d.subscriber,d.attempts,c.state,
              jsonb_build_object('id',e.id,'topic',e.topic,'payload',e.payload)::text as body
            """,(rs,n)->new Job(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),
                rs.getString(3),rs.getString(6),rs.getInt(4),"SENDING".equals(rs.getString(5))),leaseSeconds);
        jobs.stream().filter(Job::recovered).forEach(job->log(job,"LEASE_RECOVERED",0));
        return jobs.stream().findFirst();
    }

    private void log(Job job,String result,long elapsed) {
        db.update("insert into history(delivery_id,worker,outcome,elapsed_ms) values(?,?,?,?)",
            job.id,worker,result,elapsed);
    }

    void defer(Job job) {
        db.update("""
            update delivery set state='RETRY',due=now()+interval '150 milliseconds',lease=null
            where id=? and lease=?
            """,job.id,job.lease);
    }

    static String next(int code,int attempts) {
        if (code>=200 && code<300) return "SENT";
        boolean transientError=code==0 || code==408 || code==429 || code>=500;
        return transientError && attempts<5 ? "RETRY" : "DEAD";
    }

    @Transactional
    public String settle(Job job,int code,long elapsed) {
        int attempt=job.attempts+1;
        String state=next(code,attempt);
        long delay=(500L << Math.min(attempt-1,6))+ThreadLocalRandom.current().nextLong(250);
        int changed=db.update("""
            update delivery set state=?,due=now()+? * interval '1 millisecond',
                attempts=attempts+1,lease=null,updated=now() where id=? and lease=?
            """,state,delay,job.id,job.lease);
        if (changed==0) return "STALE";
        log(job,code==0?"NETWORK_ERROR":"HTTP_"+code,elapsed);
        return state;
    }
}
