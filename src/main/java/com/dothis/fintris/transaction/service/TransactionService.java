package com.dothis.fintris.transaction.service;

import com.dothis.fintris.account.code.AccountErrorCode;
import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.account.repository.LinkedAccountRepository;
import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockTransfer;
import com.dothis.fintris.block.repository.BlockTransferRepository;
import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.repository.CategoryRepository;
import com.dothis.fintris.contextquestion.entity.ContextQuestion;
import com.dothis.fintris.contextquestion.entity.QuestionStatus;
import com.dothis.fintris.contextquestion.repository.ContextQuestionRepository;
import com.dothis.fintris.contextquestion.service.ContextQuestionText;
import com.dothis.fintris.dutchpay.entity.DutchPayTransaction;
import com.dothis.fintris.dutchpay.repository.DutchPayTransactionRepository;
import com.dothis.fintris.dutchpay.service.DutchPayRecalculator;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.transaction.code.TransactionErrorCode;
import com.dothis.fintris.transaction.dto.TransactionListFilter;
import com.dothis.fintris.transaction.dto.TransactionListResponse;
import com.dothis.fintris.transaction.dto.TransactionListResponse.Allocation;
import com.dothis.fintris.transaction.dto.TransactionListResponse.Counts;
import com.dothis.fintris.transaction.dto.TransactionListResponse.Day;
import com.dothis.fintris.transaction.dto.TransactionListResponse.Item;
import com.dothis.fintris.transaction.dto.TransactionListResponse.PendingQuestion;
import com.dothis.fintris.transaction.dto.TransactionListResponse.Period;
import com.dothis.fintris.transaction.dto.TransactionListResponse.Summary;
import com.dothis.fintris.transaction.dto.TransactionResponse;
import com.dothis.fintris.transaction.dto.TransactionResponse.AccountItem;
import com.dothis.fintris.transaction.dto.TransactionReviewRequest;
import com.dothis.fintris.transaction.dto.TransactionReviewResponse;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionSource;
import com.dothis.fintris.transaction.entity.TransactionStatus;
import com.dothis.fintris.transaction.repository.DayTotal;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import com.dothis.fintris.transaction.repository.TransactionTotals;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TransactionService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    static final String ALLOCATION_NOTE = "앱 안에서만 나눈 돈이라 쓴 돈에 안 잡혀요";

    private final TransactionRepository transactionRepository;
    private final LinkedAccountRepository linkedAccountRepository;
    private final CategoryRepository categoryRepository;
    private final BlockReflector blockReflector;
    private final ContextQuestionRepository contextQuestionRepository;
    private final DutchPayTransactionRepository dutchPayTransactionRepository;
    private final DutchPayRecalculator dutchPayRecalculator;
    private final BlockTransferRepository blockTransferRepository;
    private final PreConfirmBlockLabeler preConfirmBlockLabeler;

    public TransactionResponse getTransaction(Long userId, Long transactionId) {
        return withDutchPay(ownedTransaction(userId, transactionId));
    }

    private TransactionResponse withDutchPay(Transaction transaction) {
        return TransactionResponse.from(transaction,
                dutchPayTransactionRepository.findByTransaction_Id(transaction.getId()).orElse(null));
    }

    // 카테고리가 바뀌면 연결된 블록이 달라질 수 있어 블록 반영을 다시 맞춘다. 블록 충돌이면 409 BLOCK_VERSION_CONFLICT
    // TODO: 개인 사전(수정한 가맹점 → 카테고리) 저장 위치가 정해지면 함께 저장한다
    @Transactional
    public TransactionResponse changeCategory(Long userId, Long transactionId, Long categoryId) {
        Transaction transaction = ownedTransaction(userId, transactionId);
        Category category = categoryRepository.findById(categoryId)
                .orElseThrow(() -> GeneralException.of(TransactionErrorCode.TRANSACTION_CATEGORY_NOT_FOUND));
        transaction.changeCategoryByUser(category);
        blockReflector.reconcile(transaction, blockReflector.blocksConfirmedAt(userId).orElse(null));
        return withDutchPay(transaction);
    }

    // 절약 후보에서 뺀 지출 다시 포함 (05 후보에서 뺀 지출). 빠져 있지 않은 거래면 그대로 둔다
    @Transactional
    public TransactionResponse includeInSaving(Long userId, Long transactionId) {
        Transaction transaction = ownedTransaction(userId, transactionId);
        transaction.includeInSaving();
        return withDutchPay(transaction);
    }

    // 확인 필요 거래 처리 (09 내역). KEEP은 확정, DELETE는 블록에서 뺀 돈을 돌려주고 지운다
    // 은행·카드에서 가져온 거래는 지워도 다음 동기화에 다시 들어오므로 직접 입력·결제 알림 거래만 지운다
    @Transactional
    public TransactionReviewResponse review(Long userId, Long transactionId, TransactionReviewRequest.Action action) {
        Transaction transaction = ownedTransaction(userId, transactionId);
        if (transaction.getStatus() != TransactionStatus.NEEDS_REVIEW) {
            throw GeneralException.of(TransactionErrorCode.TRANSACTION_NOT_REVIEWABLE);
        }
        if (action == TransactionReviewRequest.Action.KEEP) {
            transaction.confirmReview();
            return new TransactionReviewResponse(transactionId, action, withDutchPay(transaction));
        }
        if (transaction.getSource() == TransactionSource.CODEF) {
            throw GeneralException.of(TransactionErrorCode.TRANSACTION_NOT_DELETABLE);
        }
        // 취소로 표시하면 반영 대상이 아니게 되어 reconcile이 블록에 뺀 금액을 돌려준다
        transaction.cancel();
        blockReflector.reconcile(transaction, blockReflector.blocksConfirmedAt(userId).orElse(null));
        // 더치페이에 묶여 있으면 묶음에서 빼고 남은 거래로 다시 계산한다
        dutchPayRecalculator.unlink(transaction);
        transactionRepository.delete(transaction);
        return new TransactionReviewResponse(transactionId, action, null);
    }

    private Transaction ownedTransaction(Long userId, Long transactionId) {
        Transaction transaction = transactionRepository.findById(transactionId)
                .orElseThrow(() -> GeneralException.of(TransactionErrorCode.TRANSACTION_NOT_FOUND));
        if (!transaction.isOwnedBy(userId)) {
            throw GeneralException.of(TransactionErrorCode.TRANSACTION_FORBIDDEN);
        }
        return transaction;
    }

    // 요약·건수는 계좌·블록 조건만 따르고, filter(확인 필요·임시)는 목록과 날짜별 합계에만 건다
    // keyword: 거래처(가맹점·받는 사람) 이름 검색. 목록과 날짜별 합계에만 걸고 요약·건수는 그대로 둔다
    public TransactionListResponse getTransactions(Long userId, YearMonth month, Long linkedAccountId, Long blockId,
                                                   TransactionListFilter filter, String keyword, int page, int size) {
        String like = likePattern(keyword);
        LocalDate today = LocalDate.now(KST);
        YearMonth target = month != null ? month : YearMonth.from(today);
        LocalDateTime from = target.atDay(1).atStartOfDay();
        LocalDateTime to = target.plusMonths(1).atDay(1).atStartOfDay();
        TransactionStatus status = filter.getStatus();

        AccountItem account = linkedAccountId == null ? null : AccountItem.from(ownedAccount(userId, linkedAccountId));

        // 블록 확정 전 거래도 블록 이름을 붙이고 블록 필터에 넣는다. 잔액·다른 화면 합계에는 넣지 않는다 (QA 22행)
        Map<Long, Block> labels = preConfirmBlockLabeler.labels(userId, from, to);
        Collection<Long> extraIds = labeledIds(labels, blockId);

        TransactionTotals totals = transactionRepository.sumTotals(userId, from, to, linkedAccountId, blockId, extraIds);
        LocalDate periodEnd = target.equals(YearMonth.from(today)) ? today : target.atEndOfMonth();
        Summary summary = new Summary(new Period(target.atDay(1), periodEnd), totals.spent(),
                totals.provisionalCount(), totals.income(), null, account);
        Counts counts = new Counts(totals.needsReviewCount(), totals.provisionalCount());

        Slice<Transaction> slice = transactionRepository.findPage(userId, from, to, linkedAccountId, blockId, extraIds,
                status, like, PageRequest.of(page, size));
        Map<LocalDate, List<Item>> itemsByDate = transactionItems(slice.getContent(), labels);
        // 배분 기록은 앱 안에서만 나눈 돈이라 계좌·확인 필요·검색 조건으로 볼 때는 넣지 않는다
        if (linkedAccountId == null && status == null && like == null) {
            addAllocations(userId, blockId, itemsByDate,
                    allocationRange(userId, target, from, to, blockId, extraIds, slice, page, size));
        }
        List<Day> days = toDays(userId, itemsByDate, linkedAccountId, blockId, extraIds, status, like);

        return new TransactionListResponse(summary, pendingQuestion(userId, today), counts, days, slice.hasNext());
    }

    // 검색어 앞뒤 공백을 지우고 LIKE의 특수 문자(\\ % _)를 글자로 찾게 한다. 비어 있으면 검색하지 않는다
    static String likePattern(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        return keyword.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private PendingQuestion pendingQuestion(Long userId, LocalDate today) {
        return contextQuestionRepository
                .findFirstByUser_IdAndStatusInAndCreatedAtAfterOrderByTransaction_OccurredAtDesc(userId,
                        QuestionStatus.OPEN, ContextQuestion.answerableSince(LocalDateTime.now()))
                .map(question -> new PendingQuestion(question.getId(),
                        ContextQuestionText.text(question.getType(), question.getTransaction(), today),
                        ContextQuestionText.PENDING_SUB_TEXT))
                .orElse(null);
    }

    private LinkedAccount ownedAccount(Long userId, Long linkedAccountId) {
        LinkedAccount account = linkedAccountRepository.findById(linkedAccountId)
                .orElseThrow(() -> GeneralException.of(AccountErrorCode.ACCOUNT_NOT_FOUND));
        if (!account.isOwnedBy(userId)) {
            throw GeneralException.of(AccountErrorCode.ACCOUNT_FORBIDDEN);
        }
        return account;
    }

    // 블록 필터에 같이 넣을 확정 전 거래 id. 필터가 없거나 해당 거래가 없으면 NO_IDS
    private static Collection<Long> labeledIds(Map<Long, Block> labels, Long blockId) {
        if (blockId == null) {
            return TransactionRepository.NO_IDS;
        }
        List<Long> ids = labels.entrySet().stream()
                .filter(entry -> blockId.equals(entry.getValue().getId()))
                .map(Map.Entry::getKey).toList();
        return ids.isEmpty() ? TransactionRepository.NO_IDS : ids;
    }

    // 페이지에 담긴 거래를 날짜별로 묶는다
    private Map<LocalDate, List<Item>> transactionItems(List<Transaction> transactions, Map<Long, Block> labels) {
        Map<LocalDate, List<Item>> itemsByDate = new LinkedHashMap<>();
        if (transactions.isEmpty()) {
            return itemsByDate;
        }
        Map<Long, DutchPayTransaction> dutchPayLinks = dutchPayTransactionRepository
                .findAllByTransaction_IdIn(transactions.stream().map(Transaction::getId).toList()).stream()
                .collect(Collectors.toMap(link -> link.getTransaction().getId(), Function.identity()));
        Set<Long> answerable = answerableQuestionIds(transactions);
        for (Transaction transaction : transactions) {
            itemsByDate.computeIfAbsent(transaction.getOccurredAt().toLocalDate(), date -> new ArrayList<>())
                    .add(Item.of(TransactionResponse.from(transaction, dutchPayLinks.get(transaction.getId()),
                            transaction.getBlock() != null ? transaction.getBlock() : labels.get(transaction.getId())),
                            reviewActions(transaction, answerable)));
        }
        return itemsByDate;
    }

    // 확인 필요 거래 중 답할 수 있는 질문이 있는 거래 ID
    private Set<Long> answerableQuestionIds(List<Transaction> transactions) {
        List<Long> reviewIds = transactions.stream()
                .filter(transaction -> transaction.getStatus() == TransactionStatus.NEEDS_REVIEW)
                .map(Transaction::getId).toList();
        if (reviewIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(contextQuestionRepository.findAnswerableTransactionIds(reviewIds, QuestionStatus.OPEN,
                ContextQuestion.answerableSince(LocalDateTime.now())));
    }

    // 질문으로 답할 수 없는 확인 필요 거래는 앱에서 바로 처리하도록 선택지를 준다. 연동 거래는 지울 수 없어 KEEP만
    private static List<String> reviewActions(Transaction transaction, Set<Long> answerable) {
        if (transaction.getStatus() != TransactionStatus.NEEDS_REVIEW || answerable.contains(transaction.getId())) {
            return null;
        }
        return transaction.getSource() == TransactionSource.CODEF
                ? List.of(TransactionReviewRequest.Action.KEEP.name())
                : List.of(TransactionReviewRequest.Action.KEEP.name(), TransactionReviewRequest.Action.DELETE.name());
    }

    // 배분 기록을 넣을 날짜 범위 (start 이상, end 이하). 같은 날이 두 페이지에 걸쳐도 한 페이지에만 넣도록
    // 이 페이지는 "앞 페이지 마지막 거래 날짜(첫 페이지는 달 끝)"부터 "이 페이지 마지막 거래 다음 날(마지막 페이지는 달 시작)"까지 맡는다
    private DateRange allocationRange(Long userId, YearMonth target, LocalDateTime from, LocalDateTime to, Long blockId,
                                      Collection<Long> extraIds, Slice<Transaction> slice, int page, int size) {
        List<Transaction> transactions = slice.getContent();
        if (page > 0 && transactions.isEmpty()) {
            return null;
        }
        LocalDate end = target.atEndOfMonth();
        if (page > 0) {
            List<Transaction> previous = transactionRepository.findPage(userId, from, to, null, blockId, extraIds, null,
                    null, PageRequest.of(page * size - 1, 1)).getContent();
            if (previous.isEmpty()) {
                return null;
            }
            end = previous.getFirst().getOccurredAt().toLocalDate();
        }
        LocalDate start = slice.hasNext()
                ? transactions.getLast().getOccurredAt().toLocalDate().plusDays(1)
                : target.atDay(1);
        return start.isAfter(end) ? null : new DateRange(start, end);
    }

    private record DateRange(LocalDate start, LocalDate end) {
    }

    // 그날 나눌 돈을 블록에 나눈 기록을 하루 한 항목으로 그날 거래 뒤에 넣는다
    private void addAllocations(Long userId, Long blockId, Map<LocalDate, List<Item>> itemsByDate, DateRange range) {
        if (range == null) {
            return;
        }
        Map<LocalDate, Set<Long>> blocksByDate = new TreeMap<>();
        for (BlockTransfer transfer : blockTransferRepository.findAllocations(userId, range.start().atStartOfDay(),
                range.end().plusDays(1).atStartOfDay(), blockId)) {
            blocksByDate.computeIfAbsent(transfer.getCreatedAt().toLocalDate(), date -> new HashSet<>())
                    .add(transfer.getToBlock().getId());
        }
        blocksByDate.forEach((date, blocks) -> itemsByDate.computeIfAbsent(date, d -> new ArrayList<>())
                .add(Item.of(new Allocation("%d월 블록 배분".formatted(date.getMonthValue()), blocks.size(),
                        ALLOCATION_NOTE))));
    }

    // 최신 날짜부터. 합계는 페이지가 아니라 그날 전체 기준이다
    private List<Day> toDays(Long userId, Map<LocalDate, List<Item>> itemsByDate, Long linkedAccountId, Long blockId,
                             Collection<Long> extraIds, TransactionStatus status, String like) {
        if (itemsByDate.isEmpty()) {
            return List.of();
        }
        List<LocalDate> dates = itemsByDate.keySet().stream().sorted(Comparator.reverseOrder()).toList();
        Map<LocalDate, Long> totals = transactionRepository.sumByDay(userId, dates.getLast().atStartOfDay(),
                        dates.getFirst().plusDays(1).atStartOfDay(), linkedAccountId, blockId, extraIds, status, like).stream()
                .collect(Collectors.toMap(DayTotal::date, DayTotal::total));
        return dates.stream()
                .map(date -> new Day(date, totals.getOrDefault(date, 0L), itemsByDate.get(date)))
                .toList();
    }
}
