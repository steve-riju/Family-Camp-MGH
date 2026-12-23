package com.family.camp.backup;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.Map;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.admin.AdminAccountService;
import com.family.camp.backup.BackupDtos.BackupStatus;
import com.family.camp.backup.BackupDtos.StartBackupRequest;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.response.ApiResponse;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;

/** Admin database backup: start (password re-entered), poll status, download the ZIP. ROLE_ADMIN. */
@RestController
@RequestMapping("/api/v1/admin/backup")
public class BackupController {

    private final BackupService backups;
    private final AdminAccountService accounts;

    public BackupController(BackupService backups, AdminAccountService accounts) {
        this.backups = backups;
        this.accounts = accounts;
    }

    @GetMapping
    public ApiResponse<BackupStatus> status() {
        return ApiResponse.ok(backups.status());
    }

    @PostMapping
    public ApiResponse<BackupStatus> start(@Valid @RequestBody StartBackupRequest body, HttpServletRequest request) {
        AdminAccountService.VerifyOutcome outcome = accounts.verifyOwnPassword(body.password(), "database backup");
        if (outcome.lockedNow()) {
            HttpSession session = request.getSession(false);
            if (session != null) {
                session.invalidate();
            }
            SecurityContextHolder.clearContext();
            throw new BusinessException(ErrorCode.ADMIN_SESSION_REVOKED,
                    "Too many incorrect attempts. The account is locked for a short time; please log in again later.");
        }
        if (!outcome.verified()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("password", "The password is incorrect"));
        }
        return ApiResponse.ok(backups.start());
    }

    /**
     * Streams the ZIP on the request thread. The server copy is deleted only after every byte was written; an
     * interrupted download keeps it, so the admin can try again until it expires.
     */
    @GetMapping("/{id}/download")
    public void download(@PathVariable String id, HttpServletResponse response) throws IOException {
        BackupService.Download file = backups.prepareDownload(id);
        response.setContentType("application/zip");
        response.setContentLengthLong(file.sizeBytes());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename(file.fileName()).build().toString());
        try (InputStream in = Files.newInputStream(file.file())) {
            OutputStream out = response.getOutputStream();
            in.transferTo(out);
            out.flush();
        }
        backups.downloaded(file.id());
    }
}
