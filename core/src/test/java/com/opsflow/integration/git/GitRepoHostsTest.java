package com.opsflow.integration.git;

import com.opsflow.dao.model.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 组件凭据只能用在与组件地址一致的仓库上 */
class GitRepoHostsTest {

    @Test
    void http仓库要求主机和端口都一致() {
        Component gitlab = component("gitlab", "http://192.168.88.4:18190/");
        assertTrue(GitRepoHosts.matchesComponent(gitlab, "http://192.168.88.4:18190/qa/demo.git"));
        assertTrue(GitRepoHosts.matchesComponent(gitlab, "http://oauth2@192.168.88.4:18190/qa/demo.git"));
        assertFalse(GitRepoHosts.matchesComponent(gitlab, "http://192.168.88.4:8080/qa/demo.git"));
        assertFalse(GitRepoHosts.matchesComponent(gitlab, "http://git.example.com:18190/qa/demo.git"), "IP 和域名不算同一处");
    }

    @Test
    void 组件部署在子路径时按主机比较() {
        Component gitlab = component("gitlab", "https://git.example.com/gitlab");
        assertTrue(GitRepoHosts.matchesComponent(gitlab, "https://git.example.com/gitlab/qa/demo.git"));
        assertTrue(GitRepoHosts.matchesComponent(gitlab, "https://git.example.com:443/gitlab/qa/demo.git"));
    }

    @Test
    void SSH仓库只比较主机() {
        Component gitlab = component("gitlab", "https://git.example.com:8443");
        assertTrue(GitRepoHosts.matchesComponent(gitlab, "git@git.example.com:qa/demo.git"));
        assertTrue(GitRepoHosts.matchesComponent(gitlab, "ssh://git@git.example.com:2222/qa/demo.git"));
        assertFalse(GitRepoHosts.matchesComponent(gitlab, "git@evil.example:qa/demo.git"));
    }

    @Test
    void 未填地址的GitHub组件只匹配githubcom() {
        Component github = component("github", null);
        assertTrue(GitRepoHosts.matchesComponent(github, "https://github.com/owner/repo.git"));
        assertTrue(GitRepoHosts.matchesComponent(github, "git@github.com:owner/repo.git"));
        assertFalse(GitRepoHosts.matchesComponent(github, "https://github.com.evil.example/owner/repo.git"));
        assertFalse(GitRepoHosts.matchesComponent(github, "https://evil.example/github.com/owner/repo.git"));
    }

    @Test
    void 未填地址的GitLab组件不匹配任何仓库() {
        assertFalse(GitRepoHosts.matchesComponent(component("gitlab", null), "https://git.example.com/qa/demo.git"));
        assertFalse(GitRepoHosts.matchesComponent(component("gitlab", "https://git.example.com"), null));
    }

    @Test
    void GitHub仓库按主机精确判断() {
        assertTrue(GitRepoHosts.isGitHubRepo("https://GitHub.com/owner/repo"));
        assertTrue(GitRepoHosts.isGitHubRepo("git@github.com:owner/repo.git"));
        assertFalse(GitRepoHosts.isGitHubRepo("https://github.com.evil.example/owner/repo"));
        assertFalse(GitRepoHosts.isGitHubRepo("https://evil.example/github.com/owner/repo"));
    }

    private static Component component(String type, String url) {
        Component c = new Component();
        c.setType(type);
        c.setStatus(1);
        c.setUrl(url);
        return c;
    }
}
