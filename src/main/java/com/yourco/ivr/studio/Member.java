package com.yourco.ivr.studio;

import java.util.*;
import lombok.Value;

@Value
public class Member {
    String email, name, department, role, status;
    List<String> brands;
    String reason, decision;
    boolean delegate;
    @com.fasterxml.jackson.annotation.JsonIgnore int generation;

    public boolean admin() {
        return "ADMIN".equals(role);
    }

    public boolean technical() {
        return admin() || "DEVELOPER".equals(role);
    }

    public boolean manages() {
        return admin() || technical() && delegate;
    }

    public boolean allows(String brand) {
        return technical() || brands.contains(brand);
    }

    public static void allow(boolean condition) {
        if (!condition) throw new Denied();
    }

    public static class Denied extends RuntimeException {}
}
