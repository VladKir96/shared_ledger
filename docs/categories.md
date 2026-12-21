# Categories

Every newly created personal or shared budget includes the following 49 default categories. A shared budget invite loads that budget’s existing catalog. All bundled names work offline.

## Editing and display

Choose the category type in **Settings → Categories**, then select **Add category** or edit a category. **Additional languages** holds the two optional fields alongside the current app language. Each name can be up to 80 characters after trimming. If a name matches another category in the same budget and type, SharedLedger asks before saving.

SharedLedger displays an explicit translation for the app language first. For built-ins, the bundled translation comes next. Fallbacks for custom categories are the original name, the English name, and then the first available translation. Blank optional fields use the fallback without saving it as a translation. **Restore default names** clears overrides after confirmation and takes effect when you save the category.

## Help and descriptions

Tap the question mark beside a category in a picker or in **Settings → Categories**. The sheet shows a description, typical examples, and related categories when available. Tap a related category to read it in the same sheet. Closing the sheet returns you to the same list and selection.

Offline help covers all existing defaults, including separate guidance for **Beauty & Personal Care** and **Toiletries**. The category editor has an optional multiline description field for the current language and two more under **Additional languages**. Each field accepts up to 500 characters. Blank built-in fields use the bundled description. For custom categories, fallback uses a description in the original name’s language, then English, then another available description. A custom category with every description empty has no help button.

On a built-in category, confirm **Restore default descriptions** and save to remove your overrides. Names, examples, and category metadata remain separate from descriptions. Room 12 → 13 adds description storage. Shared budgets need the [category descriptions migration](setup-guide.md#multilingual-categories-for-shared-budgets).

## Upgrading and restoring defaults

The Room 11 → 12 migration adds category metadata alongside existing fields. It uses matching historical seed metadata across a budget to identify an older default catalog. Renamed categories and categories without reliable seed metadata keep their original names as custom categories. Legacy `Toiletry` remains linked to its original transactions and counts as the toiletries category when checking what is missing.

Open **Settings → Categories → Restore missing default categories** as the budget owner to preview and select entries. Restored defaults append within each category type. An archived or deleted default already occupies its catalog slot.

## Shared budgets and files

Translations are attached to the category ID. Language preferences stay on each device. The owner can edit categories and restore missing defaults. Synchronization can combine edits to different language fields. The existing conflict dialog handles simultaneous edits to the same field. Older app versions can use the original name and their regular categories and transactions. Once the migration is deployed, their category updates preserve multilingual fields.

See [the required Supabase rollout](setup-guide.md#multilingual-categories-for-shared-budgets) and [the JSON and CSV formats](files.md).

## Expense categories

| English | Russian | Serbian Latin |
| --- | --- | --- |
| Groceries | Продукты | Namirnice |
| Restaurants | Рестораны | Restorani |
| Fast Food | Фастфуд | Brza hrana |
| Coffee & Cafés | Кофе и кафе | Kafa i kafići |
| Food Delivery | Доставка еды | Dostava hrane |
| Rent | Аренда жилья | Kirija |
| Mortgage | Ипотека | Stambeni kredit |
| Utilities | Коммунальные услуги | Komunalije |
| Internet | Интернет | Internet |
| Mobile Phone | Мобильная связь | Mobilna telefonija |
| Public Transport | Общественный транспорт | Javni prevoz |
| Taxi | Такси | Taksi |
| Fuel | Топливо | Gorivo |
| Car Maintenance | Обслуживание автомобиля | Održavanje automobila |
| Parking | Парковка | Parking |
| Healthcare | Медицина | Zdravstvene usluge |
| Pharmacy | Аптека | Apoteka |
| Fitness & Sports | Фитнес и спорт | Fitnes i sport |
| Clothing | Одежда | Odeća |
| Beauty & Personal Care | Красота и уход | Lepota i nega |
| Household | Товары для дома | Potrepštine za domaćinstvo |
| Furniture | Мебель | Nameštaj |
| Electronics | Электроника | Elektronika |
| Entertainment | Развлечения | Zabava |
| Subscriptions | Подписки | Pretplate |
| Education | Образование | Obrazovanje |
| Travel | Путешествия | Putovanja |
| Gifts | Подарки | Pokloni |
| Pets | Питомцы | Kućni ljubimci |
| Children | Дети | Deca |
| Insurance | Страхование | Osiguranje |
| Taxes & Fees | Налоги и сборы | Porezi i takse |
| Charity | Благотворительность | Dobrotvorne svrhe |
| Toiletries | Средства гигиены | Sredstva za higijenu |
| Other | Прочие расходы | Ostali troškovi |
| Tips | Чаевые | Napojnice |

## Income categories

| English | Russian | Serbian Latin |
| --- | --- | --- |
| Salary | Зарплата | Plata |
| Bonus | Премия | Bonus |
| Freelance | Фриланс | Frilens |
| Business Income | Доход от бизнеса | Prihod od poslovanja |
| Investments | Инвестиции | Investicije |
| Rental Income | Доход от аренды | Prihod od izdavanja |
| Dividends & Interest | Дивиденды и проценты | Dividende i kamate |
| Gifts Received | Полученные подарки | Primljeni pokloni |
| Refunds | Возврат средств | Povraćaj novca |
| Cashback | Кешбэк | Kešbek |
| Reimbursements | Возмещение расходов | Naknada troškova |
| Selling Items | Продажа вещей | Prodaja stvari |
| Other Income | Прочие доходы | Ostali prihodi |
