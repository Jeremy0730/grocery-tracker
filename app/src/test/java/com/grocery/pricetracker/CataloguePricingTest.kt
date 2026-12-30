package com.grocery.pricetracker

import com.grocery.pricetracker.domain.CatalogueHit
import com.grocery.pricetracker.domain.CataloguePricing
import com.grocery.pricetracker.domain.ColesCatalogue
import com.grocery.pricetracker.domain.ColesStores
import com.grocery.pricetracker.domain.ColesMatch
import com.grocery.pricetracker.domain.HalfPriceCycle
import com.grocery.pricetracker.domain.PriceObservation
import com.grocery.pricetracker.domain.UnitBasis
import com.grocery.pricetracker.data.PriceSnapshot
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType
import com.grocery.pricetracker.radar.ColesStorePrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CataloguePricingTest {

    @Test
    fun parsesRealCapturedColesBananaWeightedJsonAsPerKg() {
        // Exact structure captured from Coles live website for Bananas (id=409499):
        // pricing.now = 0.68 (approx 170g per banana), unit.ofMeasureUnits = "g" (API quirk),
        // unit.price = 4, unit.isWeighted = true, comparable = "$4.00/ 1kg".
        val payload = """
        {
          "props": {
            "pageProps": {
              "searchResults": {
                "results": [
                  {
                    "_type": "PRODUCT",
                    "id": 409499,
                    "brand": "Coles",
                    "name": "Bananas",
                    "description": "BANANAS: PER KG",
                    "size": "approx. 170g",
                    "imageUris": [{"uri": "/4/409499.jpg"}],
                    "pricing": {
                      "now": 0.68,
                      "rawPriceNow": 0.68,
                      "was": 0,
                      "unit": {
                        "quantity": 170,
                        "ofMeasureQuantity": 1,
                        "ofMeasureUnits": "g",
                        "price": 4,
                        "ofMeasureType": "g",
                        "isWeighted": true,
                        "isIncremental": false
                      },
                      "comparable": "$4.00/ 1kg",
                      "onlineSpecial": false
                    }
                  }
                ]
              }
            }
          }
        }
        """.trimIndent()

        val hits = ColesCatalogue.hitsFromNextData(payload)
        assertEquals(1, hits.size)
        val hit = hits[0]
        assertTrue(hit.weighted)
        assertEquals(68L, hit.priceCents)
        assertEquals(400L, hit.unitPriceCents)
        assertEquals("1kg", hit.unitMeasure)

        val tracked = CataloguePricing.resolve(hit, UnitType.KG)
        assertNotNull(tracked)
        assertEquals(400L, tracked!!.priceCents)
        assertEquals(UnitBasis.PER_KG, tracked.basis)
        assertNull(tracked.wasPriceCents)
        assertEquals("$4.00/kg", CataloguePricing.format(tracked.priceCents, tracked.basis))
    }

    @Test
    fun scalesWeightedWasPriceOntoPerKgBasisForHalfPriceDetection() {
        val weightedSpecial = CatalogueHit(
            id = 409499,
            name = "Bananas",
            brand = "Coles",
            size = "approx. 170g",
            description = "BANANAS: PER KG",
            uri = "/4/409499.jpg",
            weighted = true,
            priceCents = 34L,     // half-price per banana
            wasPriceCents = 68L,  // usual per banana
            unitPriceCents = 200L, // $2.00/kg on special
            unitMeasure = "1kg",
            promoLabel = "1/2 Price",
        )
        val tracked = CataloguePricing.resolve(weightedSpecial, UnitType.KG)!!
        assertEquals(200L, tracked.priceCents)
        assertEquals(400L, tracked.wasPriceCents)
        assertEquals(UnitBasis.PER_KG, tracked.basis)

        val obs = PriceObservation(
            weekStart = 20817L,
            priceCents = tracked.priceCents,
            wasPriceCents = tracked.wasPriceCents,
            unitPriceCents = tracked.priceCents,
            unitBasis = tracked.basis,
            promoLabel = weightedSpecial.promoLabel,
        )
        assertEquals(0.5, HalfPriceCycle.ratioToWas(obs)!!, 0.001)
        assertTrue(HalfPriceCycle.isHalfPrice(obs, null))
    }

    @Test
    fun convertsDeliPer100gToPerKgForWeightedItems() {
        val deli = CatalogueHit(
            id = 999001,
            name = "Triple Smoked Leg Ham",
            brand = "Coles Deli",
            size = "approx. 100g",
            description = "DELI PER KG",
            uri = "/9/999001.jpg",
            weighted = true,
            priceCents = 250L,
            unitPriceCents = 250L,
            unitMeasure = "100g",
        )
        val tracked = CataloguePricing.resolve(deli, UnitType.KG)!!
        assertEquals(2500L, tracked.priceCents)
        assertEquals(UnitBasis.PER_KG, tracked.basis)
    }

    @Test
    fun keepsFixedPackOwnPriceWithoutNormalizingTo100g() {
        val yoghurt = CatalogueHit(
            id = 1198515,
            name = "Thick & Creamy Mango Passionfruit Yoghurt",
            brand = "Dairy Farmers",
            size = "150g",
            description = "Yoghurt",
            uri = "/1/1198515.jpg",
            weighted = false,
            priceCents = 195L,
            wasPriceCents = 330L,
            unitPriceCents = 130L,
            unitMeasure = "100g",
            promoLabel = "1/2 Price",
        )
        val tracked = CataloguePricing.resolve(yoghurt, UnitType.EACH)!!
        assertEquals(195L, tracked.priceCents)
        assertEquals(330L, tracked.wasPriceCents)
        assertEquals(UnitBasis.EACH, tracked.basis)
        assertEquals("$1.95", CataloguePricing.format(tracked.priceCents, tracked.basis))
    }

    @Test
    fun rejectsCompoundFalseMatchAndFixedVsWeightedMismatch() {
        val stirFry = CatalogueHit(
            id = 777001,
            name = "Asian Style Vegetable Stir Fry Kit with Bean Shoots",
            brand = "Coles",
            size = "350g",
            description = "Stir fry kit",
            uri = "/7/777001.jpg",
            weighted = false,
            priceCents = 650L,
        )
        val realBeanShoots = CatalogueHit(
            id = 777002,
            name = "Australian Bean Shoots",
            brand = "Coles",
            size = "350g",
            description = "Fresh bean shoots",
            uri = "/7/777002.jpg",
            weighted = false,
            priceCents = 250L,
        )
        val picked = ColesMatch.best("Coles Bean Shoots Prepacked 350g", listOf(stirFry, realBeanShoots))
        assertEquals(777002, picked?.id)
        assertFalse(ColesMatch.isAcceptable("Coles Bean Shoots Prepacked 350g", stirFry))

        // Loose per-kg query prefers weighted loose item over a 3kg prepacked bag
        val bag3kg = CatalogueHit(
            id = 888001,
            name = "Navel Oranges Prepacked Bag",
            brand = "Coles",
            size = "3kg",
            description = "3kg bag",
            uri = "/8/888001.jpg",
            weighted = false,
            priceCents = 900L,
        )
        val looseOrange = CatalogueHit(
            id = 888002,
            name = "Navel Oranges",
            brand = "Coles",
            size = "approx. 240g",
            description = "NAVEL ORANGES: PER KG",
            uri = "/8/888002.jpg",
            weighted = true,
            priceCents = 120L,
            unitPriceCents = 500L,
            unitMeasure = "1kg",
        )
        val pickedOrange = ColesMatch.best("Orange Navel per kg", listOf(bag3kg, looseOrange))
        assertEquals(888002, pickedOrange?.id)
    }

    @Test
    fun stripsPrepackedNoiseFromSearchQueries() {
        val queries = ColesMatch.searchQueries("Coles Bean Shoots Prepacked 350g")
        assertTrue(queries.contains("Coles Bean Shoots 350g"))
        assertTrue(queries.contains("Bean Shoots 350g"))
    }


    @Test
    fun normalizesAndExtractsColesStoreIdFromCookiesAndNextData() {
        assertEquals("0404", ColesStorePrefs.normalizeStoreId("404"))
        assertEquals("0404", ColesStorePrefs.normalizeStoreId("0404"))
        assertEquals("0404", ColesStorePrefs.normalizeStoreId("0404CC0404"))
        assertNull(ColesStorePrefs.normalizeStoreId(""))

        val cookie = "shopping-method=clickAndCollect; fulfillmentStoreId=0404CC0404; foo=bar"
        assertEquals("0404", ColesStorePrefs.parseStoreIdFromCookie(cookie))

        val nextJson = """{"props":{"initialState":{"storeId":"7674","fulfillment":{"fulfillmentStoreId":"0404"}}}}"""
        assertEquals("0404", ColesCatalogue.extractStoreId(nextJson))
    }

    @Test
    fun doesNotMixDefaultAndLocalStoreSnapshotsInHistory() {
        val snaps = listOf(
            PriceSnapshot(
                id = 1, watchId = 1, productId = 1, store = Store.COLES,
                capturedAt = 1L, weekStart = 20810L, priceCents = 400L,
                unitPriceCents = 400L, unitBasis = UnitBasis.PER_KG.name,
                source = "coles_catalogue", storeCode = "default",
            ),
            PriceSnapshot(
                id = 2, watchId = 1, productId = 1, store = Store.COLES,
                capturedAt = 2L, weekStart = 20817L, priceCents = 350L,
                unitPriceCents = 350L, unitBasis = UnitBasis.PER_KG.name,
                source = "coles_catalogue", storeCode = "0404",
            ),
        )
        val obs = CataloguePricing.observationsFor(snaps, isKg = true)
        assertEquals(1, obs.size)
        assertEquals(350L, obs[0].unitPriceCents)
    }

    @Test
    fun multiStoreLowestAndFrequentDetection() {
        val frequent = ColesStores.detectFrequentStores(
            listOf("Coles Casuarina", "Coles Darwin", "Coles Casuarina", "Palmerston"),
        )
        assertEquals(listOf("0404", "0460", "0450"), frequent.map { it.id })
        assertEquals(listOf("0460", "0404"), ColesStores.parseStoreList("Darwin, 404, 0460"))
        assertEquals("Coles Darwin", ColesStores.displayName("0460"))
        assertEquals("0472", ColesStores.resolve("Northlakes")?.id)
        assertEquals("inStore", com.grocery.pricetracker.radar.ColesStorePrefs.parseCookieValue("a=1; shopping-method=inStore; b=2", "shopping-method"))

        val snaps = listOf(
            PriceSnapshot(
                watchId = 1, productId = 1, store = Store.COLES, capturedAt = 100L, weekStart = 20452L,
                priceCents = 290, wasPriceCents = null, unitPriceCents = 290, unitBasis = "EACH",
                promoLabel = null, source = "coles_catalogue", storeCode = "0404",
            ),
            PriceSnapshot(
                watchId = 1, productId = 1, store = Store.COLES, capturedAt = 200L, weekStart = 20452L,
                priceCents = 190, wasPriceCents = null, unitPriceCents = 190, unitBasis = "EACH",
                promoLabel = null, source = "coles_catalogue", storeCode = "0460",
            ),
        )
        val summary = CataloguePricing.summarizeCurrentWeek(snaps, isKg = false)!!
        assertEquals("0460", summary.lowest.storeCode)
        assertEquals("Coles Darwin", summary.lowest.storeName)
        assertEquals(190L, summary.lowest.priceCents)
        assertEquals(listOf("0460", "0404"), summary.quotes.map { it.storeCode })

        val obs = CataloguePricing.observationsFor(snaps, isKg = false)
        assertEquals(1, obs.size)
        assertEquals(190L, obs.first().priceCents)
    }
}
