package com.opsflow.web.controller;

import com.opsflow.api.dto.InboxMessageDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.service.InboxMessageService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpSession;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/inbox")
public class InboxMessageController {

    @Autowired
    private InboxMessageService inboxMessageService;

    @GetMapping("/list")
    public List<InboxMessageDTO> list(@RequestParam(required = false) Boolean unreadOnly,
                                      @RequestParam(required = false, defaultValue = "30") Integer limit,
                                      HttpSession session) {
        return inboxMessageService.listMine(currentUser(session), unreadOnly, limit != null ? limit : 30);
    }

    @GetMapping("/unread-count")
    public Map<String, Object> unreadCount(HttpSession session) {
        Map<String, Object> result = new HashMap<>();
        result.put("count", inboxMessageService.countUnread(currentUser(session)));
        return result;
    }

    @PostMapping("/{id}/read")
    public Map<String, Object> markRead(@PathVariable Long id, HttpSession session) {
        inboxMessageService.markRead(id, currentUser(session));
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        return result;
    }

    @PostMapping("/read-all")
    public Map<String, Object> markAllRead(HttpSession session) {
        inboxMessageService.markAllRead(currentUser(session));
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        return result;
    }

    /** 「我的消息」页：分页查询自己的站内信，参数见 InboxMessageService#pageMine */
    @GetMapping("/page")
    public Map<String, Object> page(@RequestParam(required = false) Integer page,
                                    @RequestParam(required = false) Integer size,
                                    @RequestParam(required = false) Integer readFlag,
                                    @RequestParam(required = false) String msgType,
                                    @RequestParam(required = false) String keyword,
                                    HttpSession session) {
        return inboxMessageService.pageMine(currentUser(session), page, size, readFlag, msgType, keyword);
    }

    /** 批量标为已读，body {"ids":[...]}，最多 200 个，只改自己的 */
    @PostMapping("/read")
    public Map<String, Object> markReadBatch(@RequestBody(required = false) Map<String, Object> body, HttpSession session) {
        String username = currentUser(session);
        int updated = inboxMessageService.markReadByIds(username, ids(body));
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("updated", updated);
        return result;
    }

    /** 批量删除，body {"ids":[...]}，最多 200 个，只删自己的（未读也删） */
    @PostMapping("/delete")
    public Map<String, Object> deleteBatch(@RequestBody(required = false) Map<String, Object> body, HttpSession session) {
        String username = currentUser(session);
        int deleted = inboxMessageService.deleteByIds(username, ids(body));
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("deleted", deleted);
        return result;
    }

    /** 删除自己的全部已读消息 */
    @PostMapping("/clear-read")
    public Map<String, Object> clearRead(HttpSession session) {
        int deleted = inboxMessageService.clearRead(currentUser(session));
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("deleted", deleted);
        return result;
    }

    /** 取请求体里的 ids：缺省为空列表；数字或数字字符串都可以，其他值报错 */
    private static List<Long> ids(Map<String, Object> body) {
        Object raw = body != null ? body.get("ids") : null;
        List<Long> ids = new ArrayList<>();
        if (raw == null) {
            return ids;
        }
        if (!(raw instanceof Collection)) {
            throw new BusinessException("ids 必须是消息 ID 列表");
        }
        for (Object item : (Collection<?>) raw) {
            if (item == null) {
                continue;
            }
            if (item instanceof Number) {
                ids.add(((Number) item).longValue());
                continue;
            }
            try {
                ids.add(Long.parseLong(String.valueOf(item).trim()));
            } catch (NumberFormatException e) {
                throw new BusinessException("ids 必须是消息 ID 列表");
            }
        }
        return ids;
    }

    private String currentUser(HttpSession session) {
        Object user = session.getAttribute("user");
        if (user == null) {
            throw new BusinessException("未登录");
        }
        return String.valueOf(user);
    }
}
