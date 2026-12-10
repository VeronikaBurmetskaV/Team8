package ua.fulla.ops;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ua.fulla.brandauth.BrandAuthService;
import ua.fulla.brandprofile.BrandProfileService;
import ua.fulla.products.BrandImportedCard;
import ua.fulla.products.GenderClassifier;
import ua.fulla.products.ProductCategory;
import ua.fulla.products.ProductService;

/**
 * Creates one demo brand from its fixture (ADR-0022) through the features' own services: account
 * and profile (brandauth), consent (brandprofile), cards as imported Drafts of the brand's site
 * and publishing through the publish gate (products). All in one transaction: a failure leaves
 * nothing behind, and the next start tries again.
 *
 * <p>Idempotent: nothing is created when the demo email is registered or any brand already has
 * the demo brand's name (e.g. the same brand made by hand in the cabinet), so a restart never
 * makes duplicates and never touches a brand made by hand. The one update: a demo brand made by
 * an earlier start (its demo email) gets the fixture's logo while its profile has none. Called only by {@link DevSeedRunner} (profile
 * {@code dev}) and by tests; the bean itself does nothing on its own.
 */
@Service
class DemoBrandSeeder {

    enum Outcome { CREATED, ALREADY_PRESENT }

    private final BrandAuthService accounts;
    private final BrandProfileService profiles;
    private final ProductService products;

    DemoBrandSeeder(BrandAuthService accounts, BrandProfileService profiles, ProductService products) {
        this.accounts = accounts;
        this.profiles = profiles;
        this.products = products;
    }

    @Transactional
    Outcome seed(DemoBrandFixture demo) {
        DemoBrandFixture.Profile profile = demo.profile();
        DemoBrandFixture.Account account = demo.account();
        Optional<UUID> existing = accounts.demoBrandId(account.email());
        if (existing.isPresent()) {
            fillLogo(existing.get(), profile);
            return Outcome.ALREADY_PRESENT;
        }
        if (profiles.nameInUse(profile.name())) {
            return Outcome.ALREADY_PRESENT;
        }
        Optional<UUID> created = accounts.registerDemo(account.email(), account.password(),
            account.contactName(), profile.name(), profile.websiteUrl());
        if (created.isEmpty()) {
            return Outcome.ALREADY_PRESENT;
        }
        UUID brandId = created.get();
        // Consent with the server's fixed text (A-17), like the checkbox in the cabinet.
        profiles.save(brandId, null, profile.name(), profile.websiteUrl(), null, null, null, true, null);
        fillLogo(brandId, profile);

        for (DemoBrandFixture.Product p : demo.products()) {
            ProductCategory category = ProductCategory.fromKey(p.category())
                .orElseThrow(() -> new IllegalStateException("Unknown category " + p.category() + " of " + p.externalId()));
            BrandImportedCard card = new BrandImportedCard(brandId, p.externalId(), demo.sourceUrl(), p.name(),
                p.priceUah(), p.photoUrl(), p.productUrl(), orEmpty(p.sizes()), orEmpty(p.colors()),
                p.material(), p.description(), category,
                GenderClassifier.classify(List.of(), p.productUrl(), p.name(), category));
            if (products.storeBrandImported(card, true) != BrandImportedCard.Result.CREATED) {
                throw new IllegalStateException("Demo card " + p.externalId() + " was not created");
            }
        }
        List<String> toPublish = demo.products().stream()
            .filter(DemoBrandFixture.Product::published).map(DemoBrandFixture.Product::externalId).toList();
        int published = products.publishImported(brandId, toPublish);
        if (published != toPublish.size()) {
            throw new IllegalStateException("Published " + published + " of " + toPublish.size() + " demo cards");
        }
        return Outcome.CREATED;
    }

    /** The fixture's logo URL, only while the profile has no logo (never replaces one). */
    private void fillLogo(UUID brandId, DemoBrandFixture.Profile profile) {
        if (profile.logoUrl() != null && !profile.logoUrl().isBlank()) {
            profiles.fillDemoLogoUrl(brandId, profile.logoUrl().strip());
        }
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}
