package com.opsflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opsflow.api.dto.CredentialDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.common.exception.NotFoundException;
import com.opsflow.common.util.RequiredFields;
import com.opsflow.dao.mapper.CredentialMapper;
import com.opsflow.dao.model.Credential;
import com.opsflow.service.CredentialService;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class CredentialServiceImpl implements CredentialService {

    private static final String MASK = "******";

    private static final Set<String> SECRET_KEYS = new HashSet<>();

    static {
        SECRET_KEYS.add("password");
        SECRET_KEYS.add("token");
        SECRET_KEYS.add("apiKey");
        SECRET_KEYS.add("clientSecret");
        SECRET_KEYS.add("privateKey");
        SECRET_KEYS.add("passphrase");
        SECRET_KEYS.add("configContent");
        SECRET_KEYS.add("kubeconfig");
    }

    @Autowired
    private CredentialMapper credentialMapper;

    @Autowired
    private com.opsflow.dao.mapper.ComponentMapper componentMapper;

    @Autowired
    private com.opsflow.dao.mapper.ClusterMapper clusterMapper;

    @Autowired
    private com.opsflow.dao.mapper.BuildNodeMapper buildNodeMapper;

    /** 与前端钥匙串类型下拉、ComponentAuthResolver#mapCredentialTypeToAuthType 保持一致 */
    private static final List<String> CREDENTIAL_TYPES = java.util.Arrays.asList(
            "username_password", "token", "api_key", "oauth", "kubeconfig", "ssh_password", "ssh_key");

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public CredentialDTO create(CredentialDTO request) {
        validateRequest(request, true);
        assertNameUnique(request.getName(), null);
        Credential credential = new Credential();
        applyFields(credential, request, true);
        credential.setStatus(request.getStatus() != null ? request.getStatus() : 1);
        credential.setCreateTime(LocalDateTime.now());
        credential.setUpdateTime(LocalDateTime.now());
        credentialMapper.insert(credential);
        return toDto(credential, true);
    }

    @Override
    public List<CredentialDTO> list(String credentialType) {
        QueryWrapper<Credential> wrapper = new QueryWrapper<>();
        if (credentialType != null && !credentialType.trim().isEmpty()) {
            wrapper.eq("credential_type", credentialType.trim());
        }
        wrapper.orderByDesc("create_time");
        return credentialMapper.selectList(wrapper).stream()
                .map(c -> toDto(c, true))
                .collect(Collectors.toList());
    }

    @Override
    public CredentialDTO getById(Long id) {
        Credential credential = credentialMapper.selectById(id);
        if (credential == null) {
            return null;
        }
        return toDto(credential, true);
    }

    @Override
    public CredentialDTO update(Long id, CredentialDTO request) {
        Credential credential = credentialMapper.selectById(id);
        if (credential == null) {
            throw new NotFoundException("钥匙不存在");
        }
        validateRequest(request, false);
        assertNameUnique(request.getName(), id);
        applyFields(credential, request, false);
        if (request.getStatus() != null) {
            credential.setStatus(request.getStatus());
        }
        credential.setUpdateTime(LocalDateTime.now());
        credentialMapper.updateById(credential);
        return toDto(credential, true);
    }

    @Override
    public boolean delete(Long id) {
        long components = componentMapper.selectCount(
                new QueryWrapper<com.opsflow.dao.model.Component>().eq("credential_id", id));
        long clusters = clusterMapper.selectCount(
                new QueryWrapper<com.opsflow.dao.model.Cluster>().eq("credential_id", id));
        long nodes = buildNodeMapper.selectCount(
                new QueryWrapper<com.opsflow.dao.model.BuildNode>().eq("credential_id", id));
        if (components > 0 || clusters > 0 || nodes > 0) {
            throw new BusinessException("该钥匙仍被 " + components + " 个组件、" + clusters
                    + " 个集群、" + nodes + " 个节点引用，请先解除关联后再删除");
        }
        return credentialMapper.deleteById(id) > 0;
    }

    private void assertNameUnique(String name, Long excludeId) {
        QueryWrapper<Credential> wrapper = new QueryWrapper<Credential>().eq("name", name.trim());
        if (excludeId != null) {
            wrapper.ne("id", excludeId);
        }
        if (credentialMapper.selectCount(wrapper) > 0) {
            throw new BusinessException("钥匙名称已存在");
        }
    }

    private void validateRequest(CredentialDTO request, boolean isCreate) {
        if (request.getName() == null || request.getName().trim().isEmpty()) {
            throw new BusinessException("钥匙名称不能为空");
        }
        if (isCreate && (request.getCredentialType() == null || request.getCredentialType().trim().isEmpty())) {
            throw new BusinessException("凭证类型不能为空");
        }
        if (request.getCredentialType() != null && !request.getCredentialType().trim().isEmpty()
                && !CREDENTIAL_TYPES.contains(request.getCredentialType().trim())) {
            throw new BusinessException("不支持的凭证类型: " + request.getCredentialType().trim()
                    + "，可选值: " + String.join(" / ", CREDENTIAL_TYPES));
        }
        if (isCreate && (request.getConfigData() == null || request.getConfigData().isEmpty())) {
            throw new BusinessException("凭证配置不能为空");
        }
    }

    private void applyFields(Credential credential, CredentialDTO request, boolean isCreate) {
        if (request.getName() != null) {
            credential.setName(request.getName().trim());
        }
        boolean typeChanged = false;
        if (request.getCredentialType() != null && !request.getCredentialType().trim().isEmpty()) {
            String type = request.getCredentialType().trim();
            typeChanged = !type.equals(credential.getCredentialType());
            credential.setCredentialType(type);
        }
        if (request.getDescription() != null) {
            credential.setDescription(request.getDescription());
        }
        if (request.getConfigData() != null) {
            Map<String, String> merged = mergeConfig(credential.getConfigData(), request.getConfigData(), isCreate);
            // 按合并后的配置校验：修改时密钥留空表示不改，旧值算数
            validateRequiredConfig(credential.getCredentialType(), merged);
            try {
                credential.setConfigData(objectMapper.writeValueAsString(merged));
            } catch (Exception e) {
                // 合并后的配置由服务端组装，写成 JSON 失败属于服务端故障（500），不是调用方的错
                throw new IllegalStateException("保存钥匙配置失败：服务端序列化出错", e);
            }
        } else if (isCreate) {
            throw new BusinessException("凭证配置不能为空");
        } else if (typeChanged) {
            // 只改了类型没带配置：库里的旧配置要满足新类型
            validateRequiredConfig(credential.getCredentialType(), parseConfig(credential.getConfigData()));
        }
    }

    private Map<String, String> mergeConfig(String existingJson, Map<String, String> incoming, boolean isCreate) {
        Map<String, String> existing = parseConfig(existingJson);
        Map<String, String> result = new HashMap<>(existing);
        for (Map.Entry<String, String> entry : incoming.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (!isCreate && isSecretKey(key) && (value == null || value.trim().isEmpty() || MASK.equals(value))) {
                continue;
            }
            if (value != null) {
                result.put(key, value);
            }
        }
        if (isCreate && result.isEmpty()) {
            throw new BusinessException("凭证配置不能为空");
        }
        return result;
    }

    /** 各类型必填的配置项，与钥匙串页面上带星号的字段一致；kubeconfig 不强制 */
    private static final Map<String, String[][]> REQUIRED_CONFIG = new HashMap<>();

    static {
        String[][] userPass = {{"username", "用户名"}, {"password", "密码"}};
        REQUIRED_CONFIG.put("username_password", userPass);
        REQUIRED_CONFIG.put("ssh_password", userPass);
        REQUIRED_CONFIG.put("token", new String[][]{{"token", "Token"}});
        REQUIRED_CONFIG.put("api_key", new String[][]{{"apiKey", "API Key"}});
        REQUIRED_CONFIG.put("oauth", new String[][]{{"clientId", "Client ID"}, {"clientSecret", "Client Secret"}});
        REQUIRED_CONFIG.put("ssh_key", new String[][]{{"username", "用户名"}, {"privateKey", "私钥"}});
    }

    /** 非密钥的必填项保存 trim 后的值；密钥原样保存 */
    static void validateRequiredConfig(String credentialType, Map<String, String> config) {
        String[][] required = credentialType == null ? null : REQUIRED_CONFIG.get(credentialType);
        if (required == null) {
            return;
        }
        for (String[] item : required) {
            String key = item[0];
            String value = config.get(key);
            if (SECRET_KEYS.contains(key)) {
                RequiredFields.requireSecret(value, item[1]);
            } else {
                config.put(key, RequiredFields.requireText(value, item[1]));
            }
        }
    }

    private Map<String, String> parseConfig(String configJson) {
        if (configJson == null || configJson.trim().isEmpty()) {
            return new HashMap<>();
        }
        try {
            return objectMapper.readValue(configJson, new TypeReference<Map<String, String>>() {});
        } catch (Exception e) {
            return new HashMap<>();
        }
    }

    private CredentialDTO toDto(Credential credential, boolean maskSecrets) {
        CredentialDTO dto = new CredentialDTO();
        BeanUtils.copyProperties(credential, dto, "configData");
        Map<String, String> config = parseConfig(credential.getConfigData());
        if (maskSecrets) {
            config = maskConfig(config);
        }
        dto.setConfigData(config);
        return dto;
    }

    private Map<String, String> maskConfig(Map<String, String> config) {
        Map<String, String> masked = new HashMap<>();
        for (Map.Entry<String, String> entry : config.entrySet()) {
            if (isSecretKey(entry.getKey()) && entry.getValue() != null && !entry.getValue().isEmpty()) {
                masked.put(entry.getKey(), MASK);
            } else {
                masked.put(entry.getKey(), entry.getValue());
            }
        }
        return masked;
    }

    private boolean isSecretKey(String key) {
        return SECRET_KEYS.contains(key);
    }
}
