package com.jclinical.automation.domain.agent;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentDescriptorTest {

    @Test
    void exposesWhetherProviderRequiresDataNotice() {
        AgentDescriptor descriptor = new AgentDescriptor(AgentProvider.DEEPSEEK, "deepseek-flash",
                List.of(new AgentModelOption("deepseek-flash", "DeepSeek Flash")), true);

        assertTrue(descriptor.requiresDataNotice());
    }
}
