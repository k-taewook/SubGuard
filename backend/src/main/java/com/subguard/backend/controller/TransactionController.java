package com.subguard.backend.controller;

import com.subguard.backend.domain.PaymentHistory;
import com.subguard.backend.domain.User;
import com.subguard.backend.service.UserService;
import com.subguard.backend.transaction.CsvFormatException;
import com.subguard.backend.transaction.CsvTransactionParser;
import com.subguard.backend.transaction.TransactionImportService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/transactions")
public class TransactionController {

    private final UserService userService;
    private final TransactionImportService importService;

    public TransactionController(UserService userService, TransactionImportService importService) {
        this.userService = userService;
        this.importService = importService;
    }

    public record TransactionResponse(Long id, LocalDate paidAt, String merchant, BigDecimal amount,
                                      PaymentHistory.Source source) {
        static TransactionResponse from(PaymentHistory p) {
            return new TransactionResponse(p.getId(), p.getPaidAt(), p.getMerchantRawName(), p.getAmount(), p.getSource());
        }
    }

    public record ImportResponse(String encoding, String dateColumn, String merchantColumn, String amountColumn,
                                 int parsed, int saved, int skipped) {
    }

    @GetMapping
    public List<TransactionResponse> transactions(Authentication authentication) {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        return importService.list(user).stream().map(TransactionResponse::from).toList();
    }

    @PostMapping(value = "/csv", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportResponse importCsv(Authentication authentication, @RequestParam("file") MultipartFile file)
            throws IOException {
        User user = userService.current((OAuth2User) authentication.getPrincipal());
        if (file.isEmpty()) {
            throw new CsvFormatException("빈 파일입니다.");
        }
        CsvTransactionParser.ParseResult result = CsvTransactionParser.parse(file.getBytes());
        int saved = importService.saveNew(user, result.transactions());
        return new ImportResponse(result.encoding(), result.dateColumn(), result.merchantColumn(),
                result.amountColumn(), result.transactions().size(), saved, result.skipped());
    }

    @ExceptionHandler(CsvFormatException.class)
    public ResponseEntity<Map<String, String>> handleFormatError(CsvFormatException e) {
        return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
    }
}
