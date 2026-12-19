# Grocery Tracker

**English** · [简体中文](README.zh-CN.md)

**Is this a good price, or was it cheaper last time?** Grocery Tracker remembers what you paid at Coles and Woolworths. Scan a barcode in the aisle and you see your price history straight away.

<p>
  <img src="docs/screenshots/en-1-orders.png" width="260" alt="Orders">
  <img src="docs/screenshots/en-2-products.png" width="260" alt="Products">
  <img src="docs/screenshots/en-3-product.png" width="260" alt="Price history of a product">
</p>

## Why you'll like it

- **No typing.** Import your shopping history automatically, or share a screenshot of an order and the app reads it for you.
- **Price history for everything you buy.** Each product shows its latest, lowest, highest and average price, with a chart of how it changed.
- **Scan in store.** Bind a product's barcode once. Next time, scan it on the shelf to see what you paid before. Type in the shelf price to see straight away whether it is cheaper or dearer than last time and than your all-time low.
- **Per item or per kg.** Fruit, veg and meat sold by weight are tracked per kilogram, so the prices compare fairly.
- **Your data stays on your phone.** No account, no server, no ads.

## Features

### Import your purchases
- **Coles**: sign in to coles.com.au inside the app and tap *Sync in background*. Your in-store purchases are imported slowly in the background, and orders you already have are skipped. Your Flybuys card must be linked to your Coles account. Product photos from those orders are saved with the items.
- **Woolworths**: not available yet, coming later.
- **Screenshots**: share one or more order screenshots to the app, or pick them from the gallery. Text recognition runs on your phone. You then check the items before they are saved.
- You type your password only on the store's official web page. The app never reads or stores it.
- A Coles product and a Woolworths product stay as two records, even when they are the same item.

### Products
- Search by name or barcode, filter by store or barcode, and sort by recent, name or times bought.
- Photograph the words on a pack to fill the search box, then look the product up in your own list.
- Add a photo to a product from the gallery, the camera or the clipboard.
- After you have signed in to Coles, Settings can fill in missing Coles product photos from the catalogue, one search at a time.
- Stores sometimes rename products. Merge the two names into one product and keep the old name as an alias, so future orders with either name are counted together.
- Fix a quantity, price or date in any purchase.

### Orders
- Filter by date range (last week, month, 3 months, year, all time or a custom range) and by store.
- See totals for spending, orders and items at a glance, with a spending chart and a breakdown by store.
- Choose how dates are shown: year-month-day, day-month-year or month-day-year.
- Long-press to select several orders and delete them together.

### Make it yours

<img src="docs/screenshots/en-themes.png" width="820" alt="Four themes: Forest green, Ocean blue, Sunset orange and Night">

- Four themes: Forest green, Ocean blue, Sunset orange and a dark Night theme.
- English and Simplified Chinese, switchable in the app on Android 13 or later.

### Backup and updates
- Export everything to a single ZIP file, including product photos and order screenshots, and restore it on any phone.
- The app checks GitHub for new versions and updates itself in a couple of taps.

## Download

Get the latest APK from [Releases](../../releases/latest) and open it on your phone. You may need to allow installing apps from your browser or file manager.

Requires Android 8.0 or later.

## Build from source

Requires JDK 17 or later and the Android SDK.

```sh
./gradlew assembleDebug
```

Every push to `main` is built by GitHub Actions and published as a signed release. Release builds are signed with the keystore in `keystore.properties` (not committed) or with the `ANDROID_KEYSTORE_*` repository secrets.

## License

Released into the public domain under [The Unlicense](LICENSE). Use it for anything, no conditions.

## Disclaimer

Grocery Tracker is an independent personal project. It is not affiliated with, endorsed by or connected to Coles Group or Woolworths Group. "Coles", "Woolworths", "Flybuys" and "Everyday Rewards" are trademarks of their respective owners. The app reads only your own purchase history, after you sign in yourself.
