package com.backend.boundedContext.product.app;

import com.backend.boundedContext.product.app.dto.AdminCategoryTreeDto;
import com.backend.boundedContext.product.app.dto.CategoryTreeDto;
import com.backend.boundedContext.product.app.dto.ProductOptionSpec;
import com.backend.boundedContext.product.app.dto.SellerDiscountDto;
import com.backend.boundedContext.product.app.dto.SellerOptionDto;
import com.backend.boundedContext.product.app.dto.SellerProductFormDto;
import com.backend.boundedContext.product.domain.Category;
import com.backend.boundedContext.product.domain.OptionStock;
import com.backend.boundedContext.product.domain.Product;
import com.backend.boundedContext.product.domain.ProductErrorCode;
import com.backend.boundedContext.product.domain.ProductOption;
import com.backend.boundedContext.product.domain.ProductPrice;
import com.backend.boundedContext.product.domain.ProductSaleStatus;
import com.backend.boundedContext.product.domain.ProductStopRequest;
import com.backend.boundedContext.product.domain.StockChangeType;
import com.backend.boundedContext.product.domain.StockHistory;
import com.backend.boundedContext.product.out.CategoryProductCount;
import com.backend.boundedContext.product.out.CategoryRepository;
import com.backend.boundedContext.product.out.OptionStockRepository;
import com.backend.boundedContext.product.out.ProductOptionRepository;
import com.backend.boundedContext.product.out.ProductRepository;
import com.backend.boundedContext.product.out.ProductStopRequestRepository;
import com.backend.boundedContext.product.out.StockHistoryRepository;
import com.backend.global.exception.DomainException;
import com.backend.shared.member.dto.SellerDto;
import com.backend.shared.member.out.MemberApi;
import com.backend.shared.product.dto.OptionSnapshotDto;
import com.backend.shared.product.dto.ProductSnapshotDto;
import com.backend.shared.product.dto.ProductUnsaleableReason;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.hibernate.Hibernate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;


@Service
@RequiredArgsConstructor
public class ProductSupport {
    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final ProductOptionRepository productOptionRepository;
    private final OptionStockRepository optionStockRepository;
    private final StockHistoryRepository stockHistoryRepository;
    private final ProductStopRequestRepository productStopRequestRepository;
    private final MemberApi memberApi;
    private final ProductImageSupport productImageSupport;
    private final ProductDiscountSupport productDiscountSupport;
    private final EntityManager entityManager;

    /**
     * 옵션 여러 개의 현재 정보. 삭제된 상품·옵션도 포함하고, 없는 ID만 빠진다.
     * 재고 행을 기준으로 옵션·상품을 함께 읽으므로, 재고 행이 없는 옵션도 없는 ID로 보고 뺀다 (재고 잠금의 404와 같은 기준).
     * 대표 이미지는 상품 ID를 모아 한 번에 조회하고, 대표 이미지가 없는 상품이면 null이다.
     * 가격은 조회 시각에 진행 중인 할인을 적용한 단가이고, 정가 단가와 할인율(기본가 기준)도 함께 준다.
     */
    public List<OptionSnapshotDto> getOptionSnapshots(Collection<Long> optionIds) {
        if (optionIds.isEmpty()) return List.of();

        List<OptionStock> stocks = optionStockRepository.findAllWithOptionAndProductByOptionIdIn(optionIds);
        Set<Product> products = stocks.stream().map(stock -> stock.getOption().getProduct()).collect(Collectors.toSet());
        Map<Long, String> thumbnailUrls = productImageSupport.getThumbnailUrls(
                products.stream().map(Product::getId).collect(Collectors.toSet()));
        Map<Long, ProductPrice> prices = productDiscountSupport.getPrices(products);

        return stocks.stream()
                .map(stock -> {
                    ProductOption option = stock.getOption();
                    Product product = option.getProduct();
                    ProductPrice price = prices.get(product.getId());
                    ProductUnsaleableReason reason = option.getUnsaleableReason();
                    return new OptionSnapshotDto(
                            option.getId(), product.getId(), product.getSellerId(), product.getName(), option.getDisplayName(),
                            price.unitPrice(option), price.listUnitPrice(option), price.discountRate(), stock.getStock(),
                            reason == null, reason, thumbnailUrls.get(product.getId()));
                })
                .toList();
    }

    /**
     * 상품 여러 개의 현재 정보 (ProductApi.getProducts). 삭제, 판매 중지된 상품도 포함하고 없는 ID만 빠진다.
     * onSale은 구매자에게 보여 줄 수 있는 상품인지(판매 중이고 카테고리 사용 중)로 정한다.
     */
    public List<ProductSnapshotDto> getProductSnapshots(Collection<Long> productIds) {
        if (productIds.isEmpty()) return List.of();

        List<Product> products = productRepository.findAllById(new HashSet<>(productIds));
        Map<Long, String> thumbnailUrls = productImageSupport.getThumbnailUrls(
                products.stream().map(Product::getId).collect(Collectors.toSet()));

        return products.stream()
                .map(product -> new ProductSnapshotDto(product.getId(), product.getSellerId(), product.getName(),
                        product.getPrice(), product.isDisplayable(), thumbnailUrls.get(product.getId())))
                .toList();
    }

    /**
     * 재고를 바꾸기 전에 상품(읽기)과 옵션 재고(쓰기)를 ID 순으로 잠그고, 옵션 ID → 재고로 돌려준다.
     * 잠금 순서는 항상 상품 → 재고다. 옵션 행은 잠그지 않으므로 옵션 정보 수정과는 서로 기다리지 않는다.
     * 없는 옵션이 있으면 404.
     *
     * <p>같은 트랜잭션에서 먼저 조회한 엔티티(예: 주문 생성 중 getOptions)는 잠금 쿼리를 다시 실행해도
     * 메모리의 옛 값을 그대로 돌려준다. 그래서 잠근 뒤 DB 값으로 다시 읽는다(refresh).
     * 잠금을 쥐고 있으므로 다시 읽은 재고는 커밋 전까지 다른 트랜잭션이 바꾸지 못한다.
     * 판매 가능 여부를 볼 옵션(삭제 여부)도 최신 값으로 다시 읽는다.
     */
    public Map<Long, OptionStock> lockStocks(Collection<Long> optionIds) {
        Set<Long> ids = new HashSet<>(optionIds);

        lockProductsForShare(productOptionRepository.findProductIdsByIdIn(ids));

        // 이 트랜잭션에서 이미 읽어 둔(메모리에 옛 값이 있는) 재고만 잠근 뒤 다시 읽는다. 처음 읽는 재고는 잠금 쿼리가 최신 값을 가져온다.
        // getReference는 SELECT 없이, 읽어 둔 재고면 그 엔티티를, 아니면 초기화되지 않은 프록시를 준다
        Set<Long> loadedStockIds = ids.stream()
                .filter(id -> Hibernate.isInitialized(entityManager.getReference(OptionStock.class, id)))
                .collect(Collectors.toSet());

        List<OptionStock> stocks = optionStockRepository.findAllForUpdateByOptionIdIn(ids);
        if (stocks.size() != ids.size()) {
            throw new DomainException(ProductErrorCode.PRODUCT_NOT_FOUND);
        }
        stocks.stream().filter(stock -> loadedStockIds.contains(stock.getId())).forEach(entityManager::refresh);
        // 옵션도 이미 읽어 둔 것만 다시 읽는다. 읽지 않은 옵션은 프록시라 처음 쓸 때(잠금 뒤) 최신 값으로 읽힌다
        stocks.stream().map(OptionStock::getOption).filter(Hibernate::isInitialized).forEach(entityManager::refresh);

        return stocks.stream().collect(Collectors.toMap(OptionStock::getId, Function.identity()));
    }

    /**
     * 재고 차감 전에 상품을 읽기 잠금하고, 옵션·상품 상태를 잠근 뒤의 최신 값으로 읽어 옵션 ID → 재고로 돌려준다.
     * 재고 행은 잠그지 않는다. 차감은 조건부 UPDATE가 하고(재고 행 잠금은 그 문장부터 커밋까지), 돌려준 재고의 수량(stock)은 옛 값이라 쓰지 않는다.
     * 옵션 삭제·상품 중지·삭제는 상품을 쓰기 잠금하므로, 읽기 잠금을 쥔 동안 읽은 판매 가능 여부는 커밋 전까지 바뀌지 않는다.
     * 없는 옵션이 있으면 404.
     */
    public Map<Long, OptionStock> readStocksForDeduct(Collection<Long> optionIds) {
        Set<Long> ids = new HashSet<>(optionIds);

        lockProductsForShare(productOptionRepository.findProductIdsByIdIn(ids));

        List<OptionStock> stocks = optionStockRepository.findAllWithOptionAndProductByOptionIdIn(ids);
        if (stocks.size() != ids.size()) {
            throw new DomainException(ProductErrorCode.PRODUCT_NOT_FOUND);
        }
        // 같은 트랜잭션에서 먼저 읽어 둔 옵션은 메모리의 옛 값이므로 잠근 뒤 DB 값으로 다시 읽는다 (lockStocks와 같은 이유)
        stocks.forEach(stock -> entityManager.refresh(stock.getOption()));

        return stocks.stream().collect(Collectors.toMap(OptionStock::getId, Function.identity()));
    }

    /**
     * 상품을 ID 순으로 읽기 잠금(FOR SHARE)하고 DB 값으로 다시 읽는다. 없는 ID는 건너뛴다.
     * 읽기 잠금끼리는 서로 막지 않고, 판매 중지·삭제(쓰기 잠금)와는 순서대로 처리된다.
     */
    public void lockProductsForShare(Collection<Long> productIds) {
        if (productIds.isEmpty()) return;

        productRepository.findAllForShareByIdIn(new HashSet<>(productIds)).forEach(entityManager::refresh);
    }

    /**
     * 판매자의 이 상태 상품을 ID 순으로 쓰기 잠금하고 DB 값으로 다시 읽는다 (판매자 전체 중지·재개용).
     * 같은 트랜잭션에서 먼저 읽어 둔 상품이 있어도 잠근 뒤의 최신 상태로 판단하기 위해 refresh한다 (lockStocks와 같은 이유).
     */
    public List<Product> lockSellerProducts(Long sellerId, ProductSaleStatus status) {
        List<Product> products = productRepository.findAllForUpdateBySellerIdAndStatus(sellerId, status);
        products.forEach(entityManager::refresh);
        return products;
    }

    /** 주문 항목 중 이 사유로 이미 재고 이력이 있는 것 */
    public Set<Long> findProcessedOrderItemIds(Collection<Long> orderItemIds, StockChangeType changeType) {
        return new HashSet<>(stockHistoryRepository.findOrderItemIds(orderItemIds, changeType));
    }

    /** 판매 기능을 쓸 수 있는 판매자 ID. 판매자가 아니거나 승인 상태가 아니면 empty (샘플 데이터용) */
    public Optional<Long> findSellableSellerId(Long memberId) {
        return memberApi.findSellerByMemberId(memberId)
                .filter(SellerDto::canSell)
                .map(SellerDto::sellerId);
    }

    /** 회원이 이 상품의 판매자인지. 판매자 상태(승인·제재 등)와 상관없이 본인 상품이면 true */
    public boolean isOwnProduct(Long memberId, Product product) {
        return memberApi.findSellerByMemberId(memberId)
                .filter(seller -> seller.sellerId().equals(product.getSellerId()))
                .isPresent();
    }

    public Category getChildCategory(String parentName, String name) {
        return categoryRepository.findByParentNameAndName(parentName, name)
                .orElseThrow(() -> new DomainException(ProductErrorCode.CATEGORY_NOT_FOUND));
    }

    /**
     * 검색에 쓸 사용 중인 소분류 ID. 없으면 전체, 대분류면 그 아래 소분류, 소분류면 그것 하나.
     * 사용 중지된 소분류는 빠지므로 결과가 비어 있을 수 있다. 없는 카테고리면 404.
     */
    public List<Long> getDisplayableCategoryIds(Long categoryId) {
        List<Category> activeChildren = categoryRepository.findAll().stream()
                .filter(category -> !category.isRoot() && category.isActive())
                .toList();
        if (categoryId == null) {
            return activeChildren.stream().map(Category::getId).toList();
        }

        Category category = getCategory(categoryId);
        return activeChildren.stream()
                .filter(child -> category.isRoot()
                        ? child.getParent().getId().equals(categoryId)
                        : child.getId().equals(categoryId))
                .map(Category::getId)
                .toList();
    }

    /** 상품 ID → 삭제되지 않은 옵션의 재고 목록 (옵션 ID 순, 옵션 포함). 옵션이 없는 상품은 키가 없다. */
    public Map<Long, List<OptionStock>> getOptionStocksByProductId(Collection<Long> productIds) {
        if (productIds.isEmpty()) return Map.of();

        return optionStockRepository.findAllWithOptionByProductIdIn(productIds).stream()
                .collect(Collectors.groupingBy(stock -> stock.getOption().getProduct().getId()));
    }

    /** 판매자 ID → 상호명. 회원 컨텍스트에 한 번만 묻는다. 없는 판매자는 키가 없다. */
    public Map<Long, String> getBusinessNames(Collection<Long> sellerIds) {
        if (sellerIds.isEmpty()) return Map.of();

        return memberApi.getSellers(sellerIds).stream()
                .collect(Collectors.toMap(SellerDto::sellerId, SellerDto::businessName));
    }

    /** 판매자의 판매 중 상품 ID (상호가 바뀌어 검색 색인을 다시 할 상품) */
    public List<Long> getOnSaleProductIdsBySeller(Long sellerId) {
        return productRepository.findIdsBySellerIdAndStatus(sellerId, ProductSaleStatus.ON_SALE);
    }

    /** 구매자에게 보여 줄 수 있는 상품. 없거나, 판매 중이 아니거나, 카테고리가 사용 중지면 404. */
    public Product getDisplayableProduct(Long productId) {
        return productRepository.findById(productId)
                .filter(Product::isDisplayable)
                .orElseThrow(() -> new DomainException(ProductErrorCode.PRODUCT_NOT_FOUND));
    }

    /** 판매자 본인의 삭제되지 않은 상품. 없거나, 다른 판매자의 상품이거나, 삭제됐으면 404. */
    public Product getSellerProduct(Long sellerId, Long productId) {
        return productRepository.findById(productId)
                .filter(product -> product.getSellerId().equals(sellerId) && !product.isDeleted())
                .orElseThrow(() -> new DomainException(ProductErrorCode.PRODUCT_NOT_FOUND));
    }

    /**
     * 판매자 본인의 삭제되지 않은 상품을 쓰기 잠금하고 DB 값으로 다시 읽는다 (삭제·중지 요청용).
     * 주문이 같은 상품을 잠그고 있으면 끝날 때까지 기다린다. 없거나 다른 판매자 상품이거나 삭제됐으면 404.
     */
    public Product lockSellerProduct(Long sellerId, Long productId) {
        Product product = lockProduct(productId);
        if (!product.getSellerId().equals(sellerId) || product.isDeleted()) {
            throw new DomainException(ProductErrorCode.PRODUCT_NOT_FOUND);
        }
        return product;
    }

    /**
     * 상품을 쓰기 잠금하고 DB 값으로 다시 읽는다 (관리자 중지용). 삭제된 상품도 돌려준다. 없으면 404.
     * 주문이 같은 상품을 잠그고 있으면 끝날 때까지 기다린다.
     */
    public Product lockProduct(Long productId) {
        Product product = productRepository.findForUpdateById(productId)
                .orElseThrow(() -> new DomainException(ProductErrorCode.PRODUCT_NOT_FOUND));
        entityManager.refresh(product);
        return product;
    }

    /**
     * 판매 중지 요청의 상품을 먼저 쓰기 잠금한 뒤 요청을 DB 값으로 다시 읽는다 (관리자 승인·반려용). 없으면 404.
     * 상품 삭제·판매자 중지 요청·다른 관리자의 처리도 같은 상품을 먼저 잠그므로, 겹치면 한쪽이 끝난 뒤의 상태로 판단한다.
     */
    public ProductStopRequest lockStopRequest(Long requestId) {
        ProductStopRequest request = productStopRequestRepository.findById(requestId)
                .orElseThrow(() -> new DomainException(ProductErrorCode.STOP_REQUEST_NOT_FOUND));
        lockProduct(request.getProduct().getId());
        entityManager.refresh(request);
        return request;
    }

    /**
     * 관리자 상품 목록의 카테고리 조건. null이면 조건 없음, 대분류면 그 자신과 아래 소분류, 소분류면 그것 하나.
     * 사용 중지된 카테고리도 포함한다. 없는 카테고리면 404.
     */
    public List<Long> getCategoryIdsForAdmin(Long categoryId) {
        if (categoryId == null) return null;

        Category category = getCategory(categoryId);
        if (!category.isRoot()) return List.of(categoryId);

        return categoryRepository.findAll().stream()
                .filter(c -> c.getId().equals(categoryId) || (!c.isRoot() && c.getParent().getId().equals(categoryId)))
                .map(Category::getId)
                .toList();
    }

    /**
     * 판매자 본인 상품(삭제 안 됨)의 옵션을 쓰기 잠금하고 읽는다 (추가금 수정·옵션 삭제용).
     * 같은 옵션을 다른 트랜잭션이 수정·삭제 중이면 커밋을 기다린 뒤 최신 값(삭제 여부 포함)을 읽는다.
     * 잠그지 않으면 삭제와 수정이 둘 다 "삭제 안 됨"을 읽고, 모든 컬럼을 UPDATE하는 수정이 삭제(deleted_at)를 덮어써 지운 옵션이 되살아난다.
     * 상품이 없거나 남의 것이거나, 옵션이 그 상품의 것이 아니면 404.
     */
    public ProductOption lockSellerOption(Long sellerId, Long productId, Long optionId) {
        Product product = getSellerProduct(sellerId, productId);
        return productOptionRepository.findByIdAndProductIdForUpdate(optionId, product.getId())
                .orElseThrow(() -> new DomainException(ProductErrorCode.PRODUCT_NOT_FOUND));
    }

    /** 판매자 본인 상품(삭제 안 됨)의 옵션. 상품이 없거나 남의 것이거나, 옵션이 그 상품의 것이 아니면 404. */
    public ProductOption getSellerOption(Long sellerId, Long productId, Long optionId) {
        Product product = getSellerProduct(sellerId, productId);
        return productOptionRepository.findById(optionId)
                .filter(option -> option.getProduct().getId().equals(product.getId()))
                .orElseThrow(() -> new DomainException(ProductErrorCode.PRODUCT_NOT_FOUND));
    }

    /**
     * 판매자 상품 수정 폼을 채우는 값. 이미지 ID는 수정할 때 남길 상세 이미지를 고르는 데 쓴다.
     * 옵션은 삭제되지 않은 조합을 옵션 ID 순으로 재고와 함께 준다 (추가금 수정·재고 조정·옵션 삭제에 쓴다).
     * 할인은 진행 중·예약된 것만 시작 시각 순으로, 지금 상태와 함께 준다 (끝난 할인은 빼고).
     */
    public SellerProductFormDto getSellerProductForm(Long sellerId, Long productId) {
        Product product = getSellerProduct(sellerId, productId);
        Category category = product.getCategory();
        List<OptionStock> stocks = getOptionStocksByProductId(Set.of(productId)).getOrDefault(productId, List.of());
        LocalDateTime now = LocalDateTime.now();

        return new SellerProductFormDto(
                product.getId(), product.getName(), product.getPrice(), product.getDescription(),
                category.getParent().getId(), category.getId(),
                productImageSupport.getThumbnail(productId), productImageSupport.getDetailImages(productId),
                product.getOptionNames(), stocks.stream().map(SellerOptionDto::from).toList(),
                productDiscountSupport.getPendingDiscounts(productId, now).stream()
                        .map(discount -> SellerDiscountDto.from(discount, now)).toList(),
                product.getIngredientsText());
    }

    /** 옵션 조합 하나를 만들고 초기 재고와 재고 이력 INIT을 남긴다. 값이 옵션 이름과 맞지 않거나 초기 재고가 범위 밖이면 예외. */
    public OptionStock addOption(Product product, ProductOptionSpec spec) {
        ProductOption option = productOptionRepository.save(ProductOption.create(product, spec.values(), spec.additionalPrice()));
        OptionStock stock = optionStockRepository.save(OptionStock.init(option, spec.stock()));
        stockHistoryRepository.save(StockHistory.ofInit(stock));
        return stock;
    }

    /**
     * 한 상품의 삭제되지 않은 옵션 조합 전체(정리된 값)를 검사한다.
     * 없으면 400(OPTION_VALUE_INVALID), {@value ProductOption#MAX_OPTIONS_PER_PRODUCT}개를 넘으면 400, 같은 조합이 있으면 409.
     * 저장 전에 검사해서 DB 유니크 인덱스 위반(500)까지 가지 않게 한다.
     */
    public void checkOptionCombinations(List<List<String>> combinations) {
        if (combinations.isEmpty()) {
            throw new DomainException(ProductErrorCode.OPTION_VALUE_INVALID);
        }
        if (combinations.size() > ProductOption.MAX_OPTIONS_PER_PRODUCT) {
            throw new DomainException(ProductErrorCode.OPTION_LIMIT_EXCEEDED);
        }
        if (new HashSet<>(combinations).size() != combinations.size()) {
            throw new DomainException(ProductErrorCode.OPTION_DUPLICATED);
        }
    }

    /** 소분류의 삭제되지 않은 상품 ID (소분류 이름·사용 여부를 바꿀 때 상품 변경을 알리려고 쓴다) */
    public List<Long> getNotDeletedProductIdsInCategory(Long categoryId) {
        return productRepository.findIdsByCategoryIdAndStatusNot(categoryId, ProductSaleStatus.DELETED);
    }

    /** 삭제되지 않은 옵션이 없거나 모두 재고 0이면 품절 */
    public static boolean isSoldOut(List<OptionStock> stocks) {
        return stocks.stream().allMatch(OptionStock::isSoldOut);
    }

    /**
     * 상품 단위로 구매자에게 보여 줄 남은 수량. 삭제되지 않은 옵션의 재고 합계가
     * 1 ~ {@value OptionStock#LOW_STOCK_THRESHOLD}개일 때만 주고, 그 외(품절 포함)에는 null.
     */
    public static Integer getLowStockRemaining(List<OptionStock> stocks) {
        int total = sumStock(stocks);
        return (total > 0 && total <= OptionStock.LOW_STOCK_THRESHOLD) ? total : null;
    }

    /** 재고 합계 (판매자·관리자 목록용) */
    public static int sumStock(List<OptionStock> stocks) {
        return stocks.stream().mapToInt(OptionStock::getStock).sum();
    }

    public long countProducts() {
        return productRepository.count();
    }

    /**
     * 판매 기능을 쓸 수 있는 판매자의 ID(seller.id)를 돌려준다.
     * role이 SELLER여도 제재·철회된 판매자가 있으므로 요청마다 승인 상태를 다시 확인한다.
     * 승인 상태가 아니면 회원 컨텍스트가 403-SELLER_NOT_APPROVED를 던진다.
     */
    public Long getSellableSellerId(Long memberId) {
        return memberApi.getApprovedSellerByMemberId(memberId).sellerId();
    }

    public Category getCategory(Long categoryId) {
        return categoryRepository.findById(categoryId)
                .orElseThrow(() -> new DomainException(ProductErrorCode.CATEGORY_NOT_FOUND));
    }

    /**
     * 사용 중인 카테고리만 정렬 순서대로 트리로 만든다.
     * 상품 수는 구매자 검색 기본값과 같은 기준(판매 중, 품절 제외)이고, 대분류는 아래 소분류 상품 수의 합이다.
     */
    public List<CategoryTreeDto> getCategoryTree() {
        List<Category> categories = categoryRepository.findAllByOrderBySortOrderAscIdAsc().stream()
                .filter(Category::isActive)
                .toList();
        Map<Long, List<Category>> childrenByParentId = groupChildrenByParentId(categories);
        Map<Long, Long> productCounts = productRepository.countByCategory(ProductSaleStatus.ON_SALE).stream()
                .collect(Collectors.toMap(CategoryProductCount::categoryId, CategoryProductCount::productCount));

        return categories.stream()
                .filter(Category::isRoot)
                .map(root -> {
                    List<CategoryTreeDto> children = childrenByParentId.getOrDefault(root.getId(), List.of()).stream()
                            .map(child -> new CategoryTreeDto(
                                    child.getId(), child.getName(), child.getDepth(), child.getSortOrder(),
                                    productCounts.getOrDefault(child.getId(), 0L), List.of()))
                            .toList();
                    return new CategoryTreeDto(
                            root.getId(), root.getName(), root.getDepth(), root.getSortOrder(),
                            children.stream().mapToLong(CategoryTreeDto::productCount).sum(), children);
                })
                .toList();
    }

    /** 사용 중지된 카테고리까지 정렬 순서대로 트리로 만든다. */
    public List<AdminCategoryTreeDto> getCategoryTreeForAdmin() {
        List<Category> categories = categoryRepository.findAllByOrderBySortOrderAscIdAsc();
        Map<Long, List<Category>> childrenByParentId = groupChildrenByParentId(categories);

        return categories.stream()
                .filter(Category::isRoot)
                .map(root -> new AdminCategoryTreeDto(
                        root.getId(), root.getName(), root.getDepth(), root.getSortOrder(), root.isActive(),
                        childrenByParentId.getOrDefault(root.getId(), List.of()).stream()
                                .map(child -> new AdminCategoryTreeDto(
                                        child.getId(), child.getName(), child.getDepth(), child.getSortOrder(),
                                        child.isActive(), List.of()))
                                .toList()))
                .toList();
    }

    /** 정렬 순서를 유지한 채 소분류를 부모 ID별로 묶는다. */
    private Map<Long, List<Category>> groupChildrenByParentId(List<Category> categories) {
        return categories.stream()
                .filter(category -> !category.isRoot())
                .collect(Collectors.groupingBy(category -> category.getParent().getId()));
    }
}
