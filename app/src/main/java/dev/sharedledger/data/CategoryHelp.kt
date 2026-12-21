package dev.sharedledger.data

internal const val CATEGORY_DESCRIPTION_LIMIT = 500

internal data class CategoryHelpText(val description: String, val examples: List<String>)

internal data class CategoryHelp(
    val translations: Map<CategoryLanguage, CategoryHelpText>,
    val related: List<String>
)

internal val defaultCategoryHelp = mapOf(
    "expense_groceries" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Food and drinks bought to eat or drink at home.",
            listOf("Produce, meat and dairy", "Bread and snacks", "Water and supermarket food")),
        CategoryLanguage.RU to CategoryHelpText("Еда и напитки для дома.",
            listOf("Овощи, фрукты, мясо и молочные продукты", "Хлеб и снеки", "Вода и продукты из супермаркета")),
        CategoryLanguage.SR to CategoryHelpText("Hrana i piće kupljeni za konzumiranje kod kuće.",
            listOf("Voće, povrće, meso i mlečni proizvodi", "Hleb i grickalice", "Voda i hrana iz supermarketa"))
    ), listOf("expense_household", "expense_toiletries")),
    "expense_restaurants" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Meals and drinks at restaurants with table service.",
            listOf("Restaurant lunches and dinners", "Family meals out", "Drinks ordered with a meal")),
        CategoryLanguage.RU to CategoryHelpText("Еда и напитки в ресторанах с обслуживанием за столом.",
            listOf("Обеды и ужины в ресторане", "Семейные походы в ресторан", "Напитки к блюдам")),
        CategoryLanguage.SR to CategoryHelpText("Obroci i piće u restoranima sa uslugom za stolom.",
            listOf("Ručak i večera u restoranu", "Porodični obroci van kuće", "Piće uz obrok"))
    ), listOf("expense_fast_food", "expense_coffee", "expense_food_delivery")),
    "expense_fast_food" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Quick meals from fast-food outlets and street vendors.",
            listOf("Burgers, sandwiches and kebabs", "Pizza by the slice and burek", "Street food and takeaway meals")),
        CategoryLanguage.RU to CategoryHelpText("Быстрые блюда в заведениях фастфуда и у уличных продавцов.",
            listOf("Бургеры, сэндвичи и кебабы", "Пицца по кусочкам и бурек", "Уличная еда и блюда навынос")),
        CategoryLanguage.SR to CategoryHelpText("Brzi obroci iz lokala brze hrane i sa uličnih štandova.",
            listOf("Burgeri, sendviči i kebab", "Parče pice i burek", "Ulična hrana i obroci za poneti"))
    ), listOf("expense_restaurants", "expense_food_delivery")),
    "expense_coffee" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Drinks and light meals at cafés and coffee shops.",
            listOf("Coffee and tea", "Pastries and desserts", "Breakfast at a café")),
        CategoryLanguage.RU to CategoryHelpText("Напитки и лёгкие блюда в кафе и кофейнях.",
            listOf("Кофе и чай", "Выпечка и десерты", "Завтрак в кафе")),
        CategoryLanguage.SR to CategoryHelpText("Piće i lagani obroci u kafeterijama i kafićima.",
            listOf("Kafa i čaj", "Peciva i deserti", "Doručak u kafiću"))
    ), listOf("expense_restaurants", "expense_fast_food")),
    "expense_food_delivery" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Prepared meals ordered for delivery, including delivery fees.",
            listOf("Orders from Wolt or Glovo", "Delivery directly from a restaurant", "Delivery charges")),
        CategoryLanguage.RU to CategoryHelpText("Готовые блюда с доставкой, включая плату за доставку.",
            listOf("Заказы через Wolt или Glovo", "Доставка напрямую из ресторана", "Плата за доставку")),
        CategoryLanguage.SR to CategoryHelpText("Gotovi obroci naručeni na kućnu adresu, uključujući trošak dostave.",
            listOf("Porudžbine preko servisa Wolt ili Glovo", "Dostava direktno iz restorana", "Naknada za dostavu"))
    ), listOf("expense_restaurants", "expense_fast_food")),
    "expense_rent" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Payments for renting a place to live.",
            listOf("Monthly apartment rent", "House rent", "Room rent")),
        CategoryLanguage.RU to CategoryHelpText("Плата за аренду жилья.",
            listOf("Ежемесячная аренда квартиры", "Аренда дома", "Аренда комнаты")),
        CategoryLanguage.SR to CategoryHelpText("Plaćanje zakupa stambenog prostora.",
            listOf("Mesečna kirija za stan", "Zakup kuće", "Zakup sobe"))
    ), listOf("expense_utilities", "expense_mortgage")),
    "expense_mortgage" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Payments toward a home mortgage.",
            listOf("Mortgage installments", "Repayment of principal", "Mortgage interest")),
        CategoryLanguage.RU to CategoryHelpText("Платежи по жилищной ипотеке.",
            listOf("Ежемесячные взносы", "Погашение основного долга", "Проценты по ипотеке")),
        CategoryLanguage.SR to CategoryHelpText("Plaćanja po stambenom kreditu.",
            listOf("Rate kredita", "Otplata glavnice", "Kamata na stambeni kredit"))
    ), listOf("expense_rent", "expense_insurance")),
    "expense_utilities" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Essential household services and building maintenance fees.",
            listOf("Electricity, water, heating and gas", "Waste collection and Infostan", "Building management fees")),
        CategoryLanguage.RU to CategoryHelpText("Коммунальные услуги и содержание жилого дома.",
            listOf("Электричество, вода, отопление и газ", "Вывоз мусора и счета Infostan", "Плата за управление домом")),
        CategoryLanguage.SR to CategoryHelpText("Komunalne usluge i održavanje stambene zgrade.",
            listOf("Struja, voda, grejanje i gas", "Odvoz smeća i Infostan", "Naknada za upravljanje zgradom"))
    ), listOf("expense_rent", "expense_internet")),
    "expense_internet" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Fixed internet and equipment for home connectivity.",
            listOf("Home broadband", "Fiber internet", "Router rental")),
        CategoryLanguage.RU to CategoryHelpText("Проводной интернет и оборудование для подключения дома.",
            listOf("Домашний широкополосный интернет", "Оптоволоконный интернет", "Аренда роутера")),
        CategoryLanguage.SR to CategoryHelpText("Fiksni internet i oprema za kućnu vezu.",
            listOf("Kućni širokopojasni internet", "Optički internet", "Iznajmljivanje rutera"))
    ), listOf("expense_mobile_phone", "expense_utilities")),
    "expense_mobile_phone" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Mobile phone and data services.",
            listOf("Monthly mobile plans", "Prepaid top-ups and data packages", "Roaming")),
        CategoryLanguage.RU to CategoryHelpText("Мобильная связь и передача данных.",
            listOf("Тарифы мобильной связи", "Пополнение баланса и пакеты интернета", "Роуминг")),
        CategoryLanguage.SR to CategoryHelpText("Usluge mobilne telefonije i prenosa podataka.",
            listOf("Mesečni mobilni paketi", "Dopuna kredita i paketi interneta", "Roming"))
    ), listOf("expense_internet")),
    "expense_public_transport" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Trips on public transport and transit passes.",
            listOf("Bus, tram, metro and train tickets", "Monthly public transport passes")),
        CategoryLanguage.RU to CategoryHelpText("Поездки на общественном транспорте и проездные.",
            listOf("Билеты на автобус, трамвай, метро и поезд", "Месячные проездные")),
        CategoryLanguage.SR to CategoryHelpText("Vožnje javnim prevozom i pretplatne karte.",
            listOf("Karte za autobus, tramvaj, metro i voz", "Mesečne karte za javni prevoz"))
    ), listOf("expense_taxi", "expense_travel")),
    "expense_taxi" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Private passenger rides paid per trip.",
            listOf("Taxi rides", "App rides such as Yandex Go", "Airport taxis")),
        CategoryLanguage.RU to CategoryHelpText("Платные поездки на такси и с частными перевозчиками.",
            listOf("Поездки на такси", "Заказы через приложения, например Yandex Go", "Такси в аэропорт")),
        CategoryLanguage.SR to CategoryHelpText("Plaćene pojedinačne vožnje privatnim prevozom.",
            listOf("Vožnje taksijem", "Vožnje naručene preko aplikacija kao što je Yandex Go", "Taksi do aerodroma"))
    ), listOf("expense_public_transport", "expense_travel")),
    "expense_fuel" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Fuel and charging for personal vehicles.",
            listOf("Gasoline, diesel and LPG", "Electric vehicle charging")),
        CategoryLanguage.RU to CategoryHelpText("Топливо и зарядка для личного транспорта.",
            listOf("Бензин, дизель и сжиженный газ", "Зарядка электромобиля")),
        CategoryLanguage.SR to CategoryHelpText("Gorivo i punjenje za lična vozila.",
            listOf("Benzin, dizel i auto-gas", "Punjenje električnog vozila"))
    ), listOf("expense_car_maintenance", "expense_parking")),
    "expense_car_maintenance" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Maintenance, repairs and upkeep for a vehicle.",
            listOf("Oil changes and spare parts", "Tires and repairs", "Car washes")),
        CategoryLanguage.RU to CategoryHelpText("Обслуживание, ремонт и уход за автомобилем.",
            listOf("Замена масла и запчасти", "Шины и ремонт", "Мойка автомобиля")),
        CategoryLanguage.SR to CategoryHelpText("Održavanje, popravke i nega automobila.",
            listOf("Zamena ulja i rezervni delovi", "Gume i popravke", "Pranje automobila"))
    ), listOf("expense_fuel", "expense_parking")),
    "expense_parking" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Fees for parking a vehicle.",
            listOf("Street parking", "Parking garages", "Monthly permits")),
        CategoryLanguage.RU to CategoryHelpText("Плата за парковку автомобиля.",
            listOf("Уличная парковка", "Платные паркинги", "Месячные разрешения")),
        CategoryLanguage.SR to CategoryHelpText("Naknade za parkiranje vozila.",
            listOf("Ulično parkiranje", "Javne garaže", "Mesečne parking dozvole"))
    ), listOf("expense_fuel", "expense_car_maintenance")),
    "expense_healthcare" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Medical services provided by healthcare professionals.",
            listOf("Doctor and dentist appointments", "Examinations and laboratory tests", "Physiotherapy")),
        CategoryLanguage.RU to CategoryHelpText("Медицинские услуги специалистов.",
            listOf("Приём врача и лечение у стоматолога", "Обследования и анализы", "Физиотерапия")),
        CategoryLanguage.SR to CategoryHelpText("Medicinske usluge zdravstvenih radnika.",
            listOf("Pregledi kod lekara i stomatologa", "Dijagnostički pregledi i laboratorijske analize", "Fizioterapija"))
    ), listOf("expense_pharmacy", "expense_insurance")),
    "expense_pharmacy" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Medicines and personal health supplies.",
            listOf("Prescription medicines and painkillers", "Vitamins", "Bandages and first-aid supplies")),
        CategoryLanguage.RU to CategoryHelpText("Лекарства и медицинские товары для личного пользования.",
            listOf("Рецептурные лекарства и обезболивающие", "Витамины", "Бинты и средства первой помощи")),
        CategoryLanguage.SR to CategoryHelpText("Lekovi i medicinski proizvodi za ličnu upotrebu.",
            listOf("Lekovi na recept i protiv bolova", "Vitamini", "Zavoji i pribor za prvu pomoć"))
    ), listOf("expense_healthcare", "expense_toiletries")),
    "expense_fitness_sports" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Sports, exercise and the equipment or services they require.",
            listOf("Gym memberships and training sessions", "Badminton court rental and sports equipment", "Swimming pool admission")),
        CategoryLanguage.RU to CategoryHelpText("Занятия спортом, тренировки, инвентарь и спортивные услуги.",
            listOf("Абонементы в зал и тренировки", "Аренда корта для бадминтона и инвентарь", "Посещение бассейна")),
        CategoryLanguage.SR to CategoryHelpText("Sport, rekreacija i potrebna oprema ili usluge.",
            listOf("Članarina u teretani i treninzi", "Iznajmljivanje terena za badminton i sportska oprema", "Ulaznice za bazen"))
    ), listOf("expense_healthcare", "expense_entertainment")),
    "expense_clothing" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Clothes, footwear and fashion accessories.",
            listOf("Shirts, trousers and jackets", "Shoes", "Bags and belts")),
        CategoryLanguage.RU to CategoryHelpText("Одежда, обувь и модные аксессуары.",
            listOf("Рубашки, брюки и куртки", "Обувь", "Сумки и ремни")),
        CategoryLanguage.SR to CategoryHelpText("Odeća, obuća i modni dodaci.",
            listOf("Košulje, pantalone i jakne", "Obuća", "Torbe i kaiševi"))
    ), listOf()),
    "expense_beauty_personal_care" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Grooming, cosmetics and beauty products or services.",
            listOf("Cosmetics and perfume", "Haircuts and salons", "Skincare and grooming products")),
        CategoryLanguage.RU to CategoryHelpText("Средства и услуги для ухода за внешностью.",
            listOf("Косметика и парфюмерия", "Стрижки и салоны красоты", "Средства для ухода за кожей и бритья")),
        CategoryLanguage.SR to CategoryHelpText("Proizvodi i usluge za negu izgleda.",
            listOf("Kozmetika i parfemi", "Šišanje i saloni lepote", "Proizvodi za negu kože i brijanje"))
    ), listOf("expense_toiletries", "expense_healthcare")),
    "expense_household" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Supplies for cleaning, running and maintaining the home.",
            listOf("Cleaning products, detergent and dish soap", "Trash bags and light bulbs", "Kitchen utensils")),
        CategoryLanguage.RU to CategoryHelpText("Товары для уборки, ухода за домом и бытовых нужд.",
            listOf("Чистящие средства, стиральный порошок и средство для посуды", "Мусорные пакеты и лампочки", "Кухонные принадлежности")),
        CategoryLanguage.SR to CategoryHelpText("Potrepštine za čišćenje i održavanje doma.",
            listOf("Sredstva za čišćenje, pranje veša i sudova", "Kese za smeće i sijalice", "Kuhinjski pribor"))
    ), listOf("expense_toiletries", "expense_furniture")),
    "expense_furniture" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Furniture and other large items for furnishing a home.",
            listOf("Beds, mattresses and sofas", "Tables and chairs", "Wardrobes")),
        CategoryLanguage.RU to CategoryHelpText("Мебель и крупные предметы обстановки дома.",
            listOf("Кровати, матрасы и диваны", "Столы и стулья", "Шкафы")),
        CategoryLanguage.SR to CategoryHelpText("Nameštaj i veći predmeti za opremanje doma.",
            listOf("Kreveti, dušeci i sofe", "Stolovi i stolice", "Ormari"))
    ), listOf("expense_household", "expense_electronics")),
    "expense_electronics" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Electronic devices, appliances and their accessories.",
            listOf("Phones and laptops", "Headphones and chargers", "Televisions and home appliances")),
        CategoryLanguage.RU to CategoryHelpText("Электроника, бытовая техника и аксессуары.",
            listOf("Телефоны и ноутбуки", "Наушники и зарядные устройства", "Телевизоры и бытовая техника")),
        CategoryLanguage.SR to CategoryHelpText("Elektronski uređaji, kućni aparati i dodatna oprema.",
            listOf("Telefoni i laptopovi", "Slušalice i punjači", "Televizori i kućni aparati"))
    ), listOf("expense_household", "expense_subscriptions")),
    "expense_entertainment" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Leisure activities and recreational events.",
            listOf("Cinema, concerts and museums", "Video games", "Escape rooms and bowling")),
        CategoryLanguage.RU to CategoryHelpText("Досуг и развлекательные мероприятия.",
            listOf("Кино, концерты и музеи", "Видеоигры", "Квесты и боулинг")),
        CategoryLanguage.SR to CategoryHelpText("Slobodno vreme i zabavni sadržaji.",
            listOf("Bioskop, koncerti i muzeji", "Video-igre", "Sobe za bekstvo i kuglanje"))
    ), listOf("expense_subscriptions")),
    "expense_subscriptions" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Recurring fees for digital services and memberships.",
            listOf("Netflix and Spotify", "ChatGPT and cloud storage", "Software subscriptions")),
        CategoryLanguage.RU to CategoryHelpText("Регулярная плата за цифровые сервисы и подписки.",
            listOf("Netflix и Spotify", "ChatGPT и облачное хранилище", "Подписки на программы")),
        CategoryLanguage.SR to CategoryHelpText("Redovne uplate za digitalne usluge i članstva.",
            listOf("Netflix i Spotify", "ChatGPT i skladištenje u oblaku", "Pretplate na softver"))
    ), listOf("expense_entertainment", "expense_education")),
    "expense_education" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Learning activities and educational materials.",
            listOf("Language and online courses", "Textbooks and tutoring", "Professional certifications")),
        CategoryLanguage.RU to CategoryHelpText("Обучение и учебные материалы.",
            listOf("Языковые и онлайн-курсы", "Учебники и занятия с репетитором", "Профессиональная сертификация")),
        CategoryLanguage.SR to CategoryHelpText("Učenje i obrazovni materijal.",
            listOf("Kursevi jezika i onlajn kursevi", "Udžbenici i privatni časovi", "Stručni sertifikati"))
    ), listOf()),
    "expense_travel" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Costs of trips and vacations.",
            listOf("Flights and hotels", "Travel packages and excursions", "Travel visas and luggage fees")),
        CategoryLanguage.RU to CategoryHelpText("Расходы на поездки и отпуск.",
            listOf("Авиабилеты и гостиницы", "Турпакеты и экскурсии", "Туристические визы и оплата багажа")),
        CategoryLanguage.SR to CategoryHelpText("Troškovi putovanja i odmora.",
            listOf("Avionske karte i hoteli", "Turistički aranžmani i izleti", "Turističke vize i naknade za prtljag"))
    ), listOf("expense_public_transport", "expense_insurance")),
    "expense_gifts" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Presents bought for other people.",
            listOf("Birthday and holiday gifts", "Flowers", "Gift cards")),
        CategoryLanguage.RU to CategoryHelpText("Подарки, купленные для других людей.",
            listOf("Подарки на день рождения и праздники", "Цветы", "Подарочные карты")),
        CategoryLanguage.SR to CategoryHelpText("Pokloni kupljeni za druge ljude.",
            listOf("Rođendanski i praznični pokloni", "Cveće", "Poklon-kartice"))
    ), listOf()),
    "expense_pets" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Products and services for domestic animals.",
            listOf("Pet food, toys and accessories", "Veterinary services", "Pet grooming")),
        CategoryLanguage.RU to CategoryHelpText("Товары и услуги для домашних животных.",
            listOf("Корм, игрушки и аксессуары", "Ветеринарные услуги", "Стрижка и уход за животными")),
        CategoryLanguage.SR to CategoryHelpText("Proizvodi i usluge za kućne ljubimce.",
            listOf("Hrana, igračke i oprema", "Veterinarske usluge", "Šišanje i nega ljubimaca"))
    ), listOf()),
    "expense_children" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Costs specific to caring for and raising children.",
            listOf("Childcare and kindergarten", "Toys and school supplies", "Baby products")),
        CategoryLanguage.RU to CategoryHelpText("Расходы на уход за детьми и их воспитание.",
            listOf("Няня и детский сад", "Игрушки и школьные принадлежности", "Товары для малышей")),
        CategoryLanguage.SR to CategoryHelpText("Troškovi nege i odgajanja dece.",
            listOf("Čuvanje dece i vrtić", "Igračke i školski pribor", "Proizvodi za bebe"))
    ), listOf("expense_education", "expense_clothing")),
    "expense_insurance" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Premiums and fees for insurance coverage.",
            listOf("Health and car insurance", "Home insurance", "Travel insurance")),
        CategoryLanguage.RU to CategoryHelpText("Взносы и платежи по страховым полисам.",
            listOf("Медицинское страхование и автострахование", "Страхование жилья", "Туристическое страхование")),
        CategoryLanguage.SR to CategoryHelpText("Premije i naknade za osiguranje.",
            listOf("Zdravstveno osiguranje i osiguranje automobila", "Osiguranje stana ili kuće", "Putno osiguranje"))
    ), listOf("expense_healthcare", "expense_car_maintenance")),
    "expense_taxes_fees" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Taxes, administrative charges and financial service fees.",
            listOf("Income tax and government fees", "Residence permits and document processing", "Bank commissions")),
        CategoryLanguage.RU to CategoryHelpText("Налоги, административные сборы и комиссии за финансовые услуги.",
            listOf("Подоходный налог и госпошлины", "Вид на жительство и оформление документов", "Банковские комиссии")),
        CategoryLanguage.SR to CategoryHelpText("Porezi, administrativne takse i naknade za finansijske usluge.",
            listOf("Porez na dohodak i državne takse", "Dozvole boravka i obrada dokumenata", "Bankarske provizije"))
    ), listOf()),
    "expense_charity" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Voluntary contributions to charitable causes.",
            listOf("Donations to charities", "Humanitarian assistance", "Fundraising contributions")),
        CategoryLanguage.RU to CategoryHelpText("Добровольные взносы на благотворительные цели.",
            listOf("Пожертвования благотворительным организациям", "Гуманитарная помощь", "Взносы на благотворительные сборы")),
        CategoryLanguage.SR to CategoryHelpText("Dobrovoljni prilozi u dobrotvorne svrhe.",
            listOf("Donacije dobrotvornim organizacijama", "Humanitarna pomoć", "Prilozi u akcijama prikupljanja sredstava"))
    ), listOf()),
    "expense_toiletries" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Everyday supplies for personal hygiene and bathroom use.",
            listOf("Shampoo, soap and toothpaste", "Toilet paper and deodorant", "Dental floss and hygiene products")),
        CategoryLanguage.RU to CategoryHelpText("Повседневные средства личной гигиены и принадлежности для ванной.",
            listOf("Шампунь, мыло и зубная паста", "Туалетная бумага и дезодорант", "Зубная нить и средства гигиены")),
        CategoryLanguage.SR to CategoryHelpText("Svakodnevna sredstva za ličnu higijenu i upotrebu u kupatilu.",
            listOf("Šampon, sapun i pasta za zube", "Toalet-papir i dezodorans", "Konac za zube i higijenski proizvodi"))
    ), listOf("expense_beauty_personal_care", "expense_household", "expense_pharmacy")),
    "expense_other" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Spending that does not fit a more specific category.",
            listOf("Miscellaneous purchases", "Unusual one-time expenses", "Uncategorized spending")),
        CategoryLanguage.RU to CategoryHelpText("Расходы, для которых нет более подходящей категории.",
            listOf("Разные мелкие покупки", "Необычные разовые расходы", "Расходы без подходящей категории")),
        CategoryLanguage.SR to CategoryHelpText("Troškovi za koje nema prikladnije kategorije.",
            listOf("Razne sitne kupovine", "Neuobičajeni jednokratni troškovi", "Troškovi bez odgovarajuće kategorije"))
    ), listOf()),
    "expense_tips" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Optional extra payments for service.",
            listOf("Restaurant tips", "Tips for couriers and taxi drivers", "Gratuities for other service workers")),
        CategoryLanguage.RU to CategoryHelpText("Добровольная доплата за обслуживание.",
            listOf("Чаевые в ресторане", "Чаевые курьерам и таксистам", "Чаевые другим работникам сферы услуг")),
        CategoryLanguage.SR to CategoryHelpText("Dobrovoljna dodatna plaćanja za uslugu.",
            listOf("Napojnice u restoranima", "Napojnice dostavljačima i taksistima", "Napojnice drugim pružaocima usluga"))
    ), listOf("expense_restaurants", "expense_food_delivery", "expense_taxi")),
    "income_salary" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Regular pay from employment.",
            listOf("Monthly salary", "Wages", "Salary advances")),
        CategoryLanguage.RU to CategoryHelpText("Регулярный доход по месту работы.",
            listOf("Месячная зарплата", "Оплата отработанных часов", "Аванс по зарплате")),
        CategoryLanguage.SR to CategoryHelpText("Redovna primanja iz radnog odnosa.",
            listOf("Mesečna plata", "Zarada po satu ili dnevnica", "Avans za platu"))
    ), listOf("income_bonus")),
    "income_bonus" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Extra pay for employment or performance.",
            listOf("Annual bonuses", "Performance awards", "Holiday bonuses")),
        CategoryLanguage.RU to CategoryHelpText("Дополнительное вознаграждение за работу или результаты.",
            listOf("Годовые премии", "Премии за результаты", "Праздничные выплаты")),
        CategoryLanguage.SR to CategoryHelpText("Dodatna primanja po osnovu rada ili učinka.",
            listOf("Godišnji bonusi", "Nagrade za učinak", "Praznični bonusi"))
    ), listOf("income_salary")),
    "income_freelance" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Income from independent professional work.",
            listOf("Contract software development", "Consulting and design", "Other freelance projects")),
        CategoryLanguage.RU to CategoryHelpText("Доход от самостоятельной профессиональной работы.",
            listOf("Разработка по договору", "Консультации и дизайн", "Другие проекты на фрилансе")),
        CategoryLanguage.SR to CategoryHelpText("Prihod od samostalnog stručnog rada.",
            listOf("Razvoj softvera po ugovoru", "Konsalting i dizajn", "Drugi frilens projekti"))
    ), listOf("income_business")),
    "income_business" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Income from running a business.",
            listOf("Business profits", "Commercial services", "Sales of goods by the business")),
        CategoryLanguage.RU to CategoryHelpText("Доход от предпринимательской деятельности.",
            listOf("Прибыль бизнеса", "Коммерческие услуги", "Продажа товаров компанией")),
        CategoryLanguage.SR to CategoryHelpText("Prihod od poslovanja.",
            listOf("Dobit od poslovanja", "Komercijalne usluge", "Prodaja robe preko firme"))
    ), listOf("income_freelance", "income_selling_items")),
    "income_investments" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Gains realized when an investment is sold or closed.",
            listOf("Gains from shares and funds", "Realized cryptocurrency gains", "Gains from other investment assets")),
        CategoryLanguage.RU to CategoryHelpText("Фактическая прибыль при продаже или закрытии инвестиции.",
            listOf("Прибыль от продажи акций и паёв фондов", "Реализованная прибыль по криптовалюте", "Прибыль от других инвестиционных активов")),
        CategoryLanguage.SR to CategoryHelpText("Dobit ostvarena prodajom ili zatvaranjem ulaganja.",
            listOf("Dobit od akcija i fondova", "Ostvarena dobit od kriptovaluta", "Dobit od druge imovine u koju se ulaže"))
    ), listOf("income_dividends_interest")),
    "income_rental" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Income from letting property or renting out other assets.",
            listOf("Apartment or house rent received", "Garage rent", "Equipment rental")),
        CategoryLanguage.RU to CategoryHelpText("Доход от сдачи имущества в аренду.",
            listOf("Арендная плата за квартиру или дом", "Аренда гаража", "Прокат оборудования")),
        CategoryLanguage.SR to CategoryHelpText("Prihod od izdavanja nekretnina ili druge imovine.",
            listOf("Kirija primljena za stan ili kuću", "Zakup garaže", "Iznajmljivanje opreme"))
    ), listOf()),
    "income_dividends_interest" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Payments earned from holding assets or keeping money on deposit.",
            listOf("Stock dividends", "Interest on bank deposits and savings", "Bond coupons")),
        CategoryLanguage.RU to CategoryHelpText("Выплаты от владения активами или размещения денег на вкладе.",
            listOf("Дивиденды по акциям", "Проценты по вкладам и накопительным счетам", "Купоны по облигациям")),
        CategoryLanguage.SR to CategoryHelpText("Primanja od držanja finansijske imovine ili novca na depozitu.",
            listOf("Dividende na akcije", "Kamata na depozite i štednju", "Kuponi na obveznice"))
    ), listOf("income_investments")),
    "income_gifts_received" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Money given to you as a personal gift.",
            listOf("Birthday money", "Holiday gifts", "Money from family or friends as a gift")),
        CategoryLanguage.RU to CategoryHelpText("Деньги, полученные в подарок.",
            listOf("Деньги на день рождения", "Денежные подарки на праздники", "Подарки от родственников или друзей")),
        CategoryLanguage.SR to CategoryHelpText("Novac dobijen kao lični poklon.",
            listOf("Novac za rođendan", "Praznični pokloni", "Novčani pokloni rodbine ili prijatelja"))
    ), listOf()),
    "income_refunds" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Money returned for a previous purchase or canceled service.",
            listOf("Returns of merchandise", "Canceled bookings", "Money returned by a merchant")),
        CategoryLanguage.RU to CategoryHelpText("Деньги, возвращённые за покупку или отменённую услугу.",
            listOf("Возврат товара", "Отменённые бронирования", "Возврат денег продавцом")),
        CategoryLanguage.SR to CategoryHelpText("Novac vraćen za prethodnu kupovinu ili otkazanu uslugu.",
            listOf("Povraćaj novca za vraćenu robu", "Otkazane rezervacije", "Povraćaj od prodavca"))
    ), listOf("income_cashback", "income_reimbursements")),
    "income_cashback" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Monetary rewards for purchases or payments.",
            listOf("Bank cashback", "Card rewards", "Cash rewards from loyalty programs")),
        CategoryLanguage.RU to CategoryHelpText("Денежные вознаграждения за покупки или платежи.",
            listOf("Банковский кешбэк", "Вознаграждения по карте", "Денежные бонусы программ лояльности")),
        CategoryLanguage.SR to CategoryHelpText("Novčane nagrade za kupovine ili plaćanja.",
            listOf("Bankarski kešbek", "Nagrade za korišćenje kartice", "Novčani bonusi programa lojalnosti"))
    ), listOf("income_refunds")),
    "income_reimbursements" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Money repaid to cover expenses you paid on someone’s behalf.",
            listOf("Employer expense reimbursements", "Business travel reimbursements", "Repayments for shared purchases")),
        CategoryLanguage.RU to CategoryHelpText("Деньги, полученные в возмещение уже оплаченных расходов.",
            listOf("Возмещение расходов работодателем", "Компенсация командировочных расходов", "Возврат доли за совместные покупки")),
        CategoryLanguage.SR to CategoryHelpText("Novac kojim vam se nadoknađuju troškovi koje ste već platili.",
            listOf("Nadoknada od poslodavca", "Naknada troškova službenog puta", "Vraćanje dela novca za zajedničke kupovine"))
    ), listOf("income_refunds")),
    "income_selling_items" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Money received from selling personal belongings.",
            listOf("Used electronics", "Second-hand furniture", "Clothing and other used goods")),
        CategoryLanguage.RU to CategoryHelpText("Доход от продажи личных вещей.",
            listOf("Бывшая в употреблении электроника", "Подержанная мебель", "Одежда и другие вещи с рук")),
        CategoryLanguage.SR to CategoryHelpText("Novac od prodaje ličnih stvari.",
            listOf("Polovna elektronika", "Polovan nameštaj", "Odeća i druge korišćene stvari"))
    ), listOf("income_business")),
    "income_other" to CategoryHelp(mapOf(
        CategoryLanguage.EN to CategoryHelpText("Income that does not fit a more specific category.",
            listOf("Occasional miscellaneous income", "Unusual one-time receipts")),
        CategoryLanguage.RU to CategoryHelpText("Доходы, для которых нет более подходящей категории.",
            listOf("Случайные небольшие поступления", "Необычные разовые поступления")),
        CategoryLanguage.SR to CategoryHelpText("Prihod za koji nema prikladnije kategorije.",
            listOf("Povremeni razni prihodi", "Neuobičajene jednokratne uplate"))
    ), listOf()),
)

internal fun Category.bundledHelp() = defaultCategoryHelp[defaultDefinition()?.key]

internal fun Category.hasHelp(): Boolean =
    bundledHelp() != null || localizedDescriptions?.values?.any(String::isNotBlank) == true

internal fun Category.description(language: CategoryLanguage): String? {
    val overrides = localizedDescriptions.orEmpty()
    fun available(key: String?) = overrides[key]?.takeIf(String::isNotBlank)
    return available(language.tag)
        ?: bundledHelp()?.translations?.get(language)?.description
        ?: available(originalLanguage)
        ?: available(CategoryLanguage.EN.tag)
        ?: CategoryLanguage.entries.firstNotNullOfOrNull { available(it.tag) }
}

internal fun normalizedCategoryDescriptions(descriptions: Map<String, String>?): Map<String, String>? =
    descriptions?.let { values ->
        require(values.keys.all { key -> CategoryLanguage.entries.any { it.tag == key } })
        values.mapValues { it.value.trim() }.filterValues(String::isNotEmpty).also { normalized ->
            require(normalized.values.all { it.length <= CATEGORY_DESCRIPTION_LIMIT }) {
                "Category descriptions can contain up to $CATEGORY_DESCRIPTION_LIMIT characters."
            }
        }
    }

/** Only update languages changed since the editor opened. */
internal fun applyCategoryTextEdits(
    base: Map<String, String>?, edited: Map<String, String>?, latest: Map<String, String>?
): Map<String, String>? {
    if (base.orEmpty() == edited.orEmpty()) return latest
    return latest.orEmpty().toMutableMap().apply {
        for (tag in base.orEmpty().keys + edited.orEmpty().keys) {
            val text = edited?.get(tag)
            if (text != base?.get(tag)) {
                if (text == null) remove(tag) else put(tag, text)
            }
        }
    }
}
