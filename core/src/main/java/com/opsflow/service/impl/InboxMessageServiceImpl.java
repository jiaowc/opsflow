package com.opsflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.opsflow.api.dto.InboxMessageDTO;
import com.opsflow.api.dto.InboxMessageDraft;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.InboxMessageMapper;
import com.opsflow.dao.model.InboxMessage;
import com.opsflow.service.InboxMessageService;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
public class InboxMessageServiceImpl implements InboxMessageService {

    public static final String BIZ_APPROVAL_RECORD = "approval_record";
    public static final String BIZ_BUILD_JOB = "build_job";

    /** 「我的消息」页：每页默认条数、上限，关键字长度上限，批量操作的 id 上限 */
    static final int DEFAULT_PAGE_SIZE = 20;
    static final int MAX_PAGE_SIZE = 100;
    static final int MAX_KEYWORD_LENGTH = 50;
    static final int MAX_BATCH_IDS = 200;

    @Autowired
    private InboxMessageMapper inboxMessageMapper;

    @Override
    public void send(Collection<String> usernames, InboxMessageDraft draft) {
        if (usernames == null || draft == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        for (String username : usernames) {
            if (!StringUtils.hasText(username)) {
                continue;
            }
            InboxMessage msg = new InboxMessage();
            msg.setUsername(username.trim());
            msg.setTitle(draft.getTitle());
            msg.setContent(draft.getContent());
            msg.setMsgType(draft.getMsgType());
            msg.setBizType(draft.getBizType());
            msg.setBizId(draft.getBizId());
            msg.setLinkPath(draft.getLinkPath());
            msg.setReadFlag(0);
            msg.setCreateTime(now);
            msg.setUpdateTime(now);
            inboxMessageMapper.insert(msg);
        }
    }

    @Override
    public void sendPipelineResult(String username, String title, String content, String buildJobId) {
        if (!StringUtils.hasText(username)) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        InboxMessage msg = new InboxMessage();
        msg.setUsername(username.trim());
        msg.setTitle(truncate(title, 200));
        msg.setContent(truncate(content, 2000));
        msg.setMsgType("pipeline");
        msg.setBizType(BIZ_BUILD_JOB);
        msg.setBizId(buildJobId);
        // 站内信点开直接到这次 Job 的详情（前端 pipeline.js 识别 ?job=）
        msg.setLinkPath(StringUtils.hasText(buildJobId) ? "/pipeline?job=" + buildJobId.trim() : "/pipeline");
        msg.setReadFlag(0);
        msg.setCreateTime(now);
        msg.setUpdateTime(now);
        inboxMessageMapper.insert(msg);
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() > max ? text.substring(0, max) : text;
    }

    @Override
    public List<InboxMessageDTO> listMine(String username, Boolean unreadOnly, int limit) {
        if (!StringUtils.hasText(username)) {
            return new ArrayList<>();
        }
        QueryWrapper<InboxMessage> wrapper = new QueryWrapper<>();
        wrapper.eq("username", username.trim());
        if (Boolean.TRUE.equals(unreadOnly)) {
            wrapper.eq("read_flag", 0);
        }
        wrapper.orderByDesc("create_time");
        if (limit > 0) {
            wrapper.last("LIMIT " + Math.min(limit, 100));
        }
        return inboxMessageMapper.selectList(wrapper).stream().map(this::toDto).collect(Collectors.toList());
    }

    @Override
    public long countUnread(String username) {
        if (!StringUtils.hasText(username)) {
            return 0;
        }
        Long count = inboxMessageMapper.selectCount(
                new QueryWrapper<InboxMessage>().eq("username", username.trim()).eq("read_flag", 0));
        return count != null ? count : 0;
    }

    @Override
    public void markRead(Long id, String username) {
        if (id == null || !StringUtils.hasText(username)) {
            return;
        }
        InboxMessage msg = inboxMessageMapper.selectById(id);
        if (msg == null || !username.trim().equalsIgnoreCase(msg.getUsername())) {
            return;
        }
        msg.setReadFlag(1);
        msg.setUpdateTime(LocalDateTime.now());
        inboxMessageMapper.updateById(msg);
    }

    @Override
    public void markAllRead(String username) {
        if (!StringUtils.hasText(username)) {
            return;
        }
        UpdateWrapper<InboxMessage> update = new UpdateWrapper<>();
        update.eq("username", username.trim()).eq("read_flag", 0);
        update.set("read_flag", 1);
        update.set("update_time", LocalDateTime.now());
        inboxMessageMapper.update(null, update);
    }

    @Override
    public void markReadByBiz(String username, String bizType, String bizId) {
        if (!StringUtils.hasText(bizType) || !StringUtils.hasText(bizId)) {
            return;
        }
        UpdateWrapper<InboxMessage> update = new UpdateWrapper<>();
        update.eq("biz_type", bizType).eq("biz_id", bizId).eq("read_flag", 0);
        if (StringUtils.hasText(username)) {
            update.eq("username", username.trim());
        }
        update.set("read_flag", 1);
        update.set("update_time", LocalDateTime.now());
        inboxMessageMapper.update(null, update);
    }

    @Override
    public void removeAllOf(String username) {
        if (!StringUtils.hasText(username)) {
            return;
        }
        inboxMessageMapper.delete(new QueryWrapper<InboxMessage>().eq("username", username.trim()));
    }

    @Override
    public void renameRecipient(String oldUsername, String newUsername) {
        if (!StringUtils.hasText(oldUsername) || !StringUtils.hasText(newUsername)
                || oldUsername.trim().equals(newUsername.trim())) {
            return;
        }
        UpdateWrapper<InboxMessage> update = new UpdateWrapper<>();
        update.eq("username", oldUsername.trim());
        update.set("username", newUsername.trim());
        update.set("update_time", LocalDateTime.now());
        inboxMessageMapper.update(null, update);
    }

    @Override
    public Map<String, Object> pageMine(String username, Integer page, Integer size, Integer readFlag,
                                        String msgType, String keyword) {
        if (readFlag != null && readFlag != 0 && readFlag != 1) {
            throw new BusinessException("readFlag 只能是 0 或 1");
        }
        String kw = keyword != null ? keyword.trim() : "";
        if (kw.length() > MAX_KEYWORD_LENGTH) {
            throw new BusinessException("关键字最多 " + MAX_KEYWORD_LENGTH + " 个字");
        }
        int safePage = page == null || page < 1 ? 1 : page;
        int safeSize = size == null || size < 1 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", 0L);
        result.put("page", safePage);
        result.put("size", safeSize);
        result.put("records", new ArrayList<InboxMessageDTO>());
        if (!StringUtils.hasText(username)) {
            return result;
        }

        QueryWrapper<InboxMessage> query = new QueryWrapper<>();
        query.eq("username", username.trim())
                .eq(readFlag != null, "read_flag", readFlag)
                .eq(StringUtils.hasText(msgType), "msg_type", msgType != null ? msgType.trim() : null);
        if (!kw.isEmpty()) {
            query.and(w -> w.like("title", kw).or().like("content", kw));
        }
        Long total = inboxMessageMapper.selectCount(query);
        result.put("total", total != null ? total : 0L);

        query.orderByDesc("create_time", "id")
                .last("LIMIT " + ((long) (safePage - 1) * safeSize) + ", " + safeSize);
        result.put("records", inboxMessageMapper.selectList(query).stream().map(this::toDto).collect(Collectors.toList()));
        return result;
    }

    @Override
    public int markReadByIds(String username, List<Long> ids) {
        List<Long> safeIds = checkIds(ids);
        if (!StringUtils.hasText(username)) {
            return 0;
        }
        UpdateWrapper<InboxMessage> update = new UpdateWrapper<>();
        update.eq("username", username.trim()).eq("read_flag", 0).in("id", safeIds);
        update.set("read_flag", 1);
        update.set("update_time", LocalDateTime.now());
        return inboxMessageMapper.update(null, update);
    }

    @Override
    public int deleteByIds(String username, List<Long> ids) {
        List<Long> safeIds = checkIds(ids);
        if (!StringUtils.hasText(username)) {
            return 0;
        }
        return inboxMessageMapper.delete(new QueryWrapper<InboxMessage>()
                .eq("username", username.trim()).in("id", safeIds));
    }

    @Override
    public int clearRead(String username) {
        if (!StringUtils.hasText(username)) {
            return 0;
        }
        return inboxMessageMapper.delete(new QueryWrapper<InboxMessage>()
                .eq("username", username.trim()).eq("read_flag", 1));
    }

    /** 去掉 null 和重复的 id；为空或超过上限时报错 */
    private static List<Long> checkIds(List<Long> ids) {
        List<Long> safeIds = ids == null ? new ArrayList<>()
                : ids.stream().filter(Objects::nonNull).distinct().collect(Collectors.toList());
        if (safeIds.isEmpty()) {
            throw new BusinessException("请选择消息");
        }
        if (safeIds.size() > MAX_BATCH_IDS) {
            throw new BusinessException("一次最多选择 " + MAX_BATCH_IDS + " 条消息");
        }
        return safeIds;
    }

    private InboxMessageDTO toDto(InboxMessage msg) {
        InboxMessageDTO dto = new InboxMessageDTO();
        BeanUtils.copyProperties(msg, dto);
        dto.setActionable(msg.getReadFlag() == null || msg.getReadFlag() == 0);
        return dto;
    }
}
