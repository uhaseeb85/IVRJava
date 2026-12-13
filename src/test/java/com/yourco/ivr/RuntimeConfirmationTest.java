package com.yourco.ivr;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.registry.BrandRulesRegistry;
import com.yourco.ivr.service.BrandService;
import com.yourco.ivr.studio.RuntimeConfirmation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.assertj.core.api.Assertions.assertThat;

class RuntimeConfirmationTest {
    @Test void confirmsOnlyMatchingEnvironmentPolicyAndTime(@TempDir Path dir) {
        ObjectMapper mapper=new ObjectMapper();
        BrandRulesRegistry writer=new BrandRulesRegistry(), reader=new BrandRulesRegistry();
        BrandService publish=new BrandService(writer,mapper,dir.toString(),new com.yourco.ivr.risk.RiskFactorCatalog());
        BrandService load=new BrandService(reader,mapper,dir.toString(),new com.yourco.ivr.risk.RiskFactorCatalog());
        RuntimeConfirmation check=new RuntimeConfirmation(publish,writer,mapper,dir.toString(),"","ivr-a","Test");
        BrandAuthConfig config=new BrandAuthConfig();
        config.setBrandId("DEMO"); config.setIdentificationOnly(true);
        publish.save(config);
        assertThat(check.pending(config,0)).containsExactly("ivr-a");
        new RuntimeConfirmation(load,reader,mapper,dir.toString(),"ivr-a","","Other").refresh();
        assertThat(check.pending(config,0)).containsExactly("ivr-a");
        new RuntimeConfirmation(load,reader,mapper,dir.toString(),"ivr-a","","Test").refresh();
        assertThat(reader.get("DEMO")).isEqualTo(config);
        assertThat(check.pending(config,0)).isEmpty();
        assertThat(check.pending(config,Long.MAX_VALUE)).containsExactly("ivr-a");
        config.setIdentificationOnly(false);
        assertThat(check.pending(config,0)).containsExactly("ivr-a");
    }
}
