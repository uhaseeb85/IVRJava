package com.yourco.ivr;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

class StudioClient {
    final TestRestTemplate http;
    final HttpHeaders headers=new HttpHeaders();
    StudioClient(TestRestTemplate http) {
        this.http=http;
        headers.set("X-IVR-Studio","1");
    }
    static StudioClient admin(TestRestTemplate http,JdbcTemplate db) {
        String id=UUID.randomUUID()+"@example.test", password=UUID.randomUUID().toString();
        Pbkdf2PasswordEncoder encoder=new Pbkdf2PasswordEncoder("",16,600000,256);
        encoder.setAlgorithm(Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
        db.update("INSERT INTO studio_user(email,name,department,role,status,brands,password_hash) VALUES(?,'Test','Engineering','ADMIN','ACTIVE','',?)",
            id,encoder.encode(password));
        StudioClient client=new StudioClient(http);
        Map<String,String> login=new HashMap<>();
        login.put("email",id); login.put("password",password);
        client.sign("login",login);
        return client;
    }
    void sign(String route,Object body) {
        ResponseEntity<JsonNode> result=post("/api/staff/"+route,body);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        headers.set(HttpHeaders.COOKIE,Objects.requireNonNull(result.getHeaders().getFirst("Set-Cookie")).split(";")[0]);
    }
    <T> ResponseEntity<T> get(String url,Class<T> type) {
        return http.exchange(url,HttpMethod.GET,new HttpEntity<>(headers),type);
    }
    ResponseEntity<JsonNode> post(String url,Object body) {
        return http.postForEntity(url,new HttpEntity<>(body,headers),JsonNode.class);
    }
}
