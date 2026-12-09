package poc.datagen;

import java.util.List;

/**
 * The synthetic vocabulary every generated value is drawn from.
 *
 * <p>None of it is real. Identifiers are deliberately malformed for their type, addresses use
 * invented roads, electronic mail uses a reserved domain and telephone numbers cannot be dialled,
 * so nothing here can be mistaken for a record about a living person.
 *
 * <p>The rare and supplementary plane characters are here on purpose: a name list that contains
 * only common characters would never show whether the encoding, the collation and the length
 * limits behave at the edges.
 */
public final class Dictionary {

    public static final List<String> SURNAMES = List.of(
            "王", "陳", "林", "黃", "張", "李", "吳", "劉", "蔡", "楊",
            "許", "鄭", "謝", "郭", "洪", "曾", "廖", "賴", "徐", "周");

    public static final List<String> GIVEN_NAMES = List.of(
            "志明", "春嬌", "家豪", "淑芬", "俊傑", "怡君", "建宏", "雅婷",
            "冠宇", "欣怡", "承翰", "詩涵", "柏翰", "宜蓁", "宗翰", "佩璇");

    /** Characters outside the common range, including one from a supplementary plane. */
    public static final List<String> RARE_CHARACTERS = List.of("𠀋", "鍹", "犇", "龘", "");

    public static final List<String> COMPANY_HEADS = List.of(
            "宏昇", "泰和", "元利", "康橋", "裕民", "順發", "長青", "大同新");

    public static final List<String> COMPANY_TAILS = List.of(
            "股份有限公司", "有限公司", "企業社", "工程行");

    public static final List<String> ROADS = List.of(
            "測試一路", "示範二街", "樣本三巷", "驗證四道", "模擬五段");

    /** City name, the first part of the postal code, and the region the branch belongs to. */
    public record City(String name, int zip1, String region) {
    }

    public static final List<City> CITIES = List.of(
            new City("臺北市", 100, "north"), new City("新北市", 220, "north"),
            new City("桃園市", 330, "north"), new City("新竹市", 300, "north"),
            new City("臺中市", 400, "central"), new City("彰化縣", 500, "central"),
            new City("南投縣", 540, "central"), new City("臺南市", 700, "south"),
            new City("高雄市", 800, "south"), new City("屏東縣", 900, "south"),
            new City("花蓮縣", 970, "east"), new City("臺東縣", 950, "east"));

    public static final List<String> TEXT_WORDS = List.of(
            "alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf", "hotel",
            "india", "juliet", "kilo", "lima", "mike", "november", "oscar", "papa");

    private Dictionary() {
    }

    /** A person name of the usual shape, with a rare character mixed in now and then. */
    public static String personName(Keyed.Stream k) {
        String name = k.pick("surname", SURNAMES) + k.pick("given", GIVEN_NAMES);
        if (k.chance("rare_name", 0.02)) {
            name = k.pick("rare_char", RARE_CHARACTERS) + name;
        }
        return name;
    }

    public static String companyName(Keyed.Stream k) {
        return k.pick("company_head", COMPANY_HEADS) + k.pick("company_tail", COMPANY_TAILS);
    }

    public static City city(Keyed.Stream k, String field) {
        return k.pick(field, CITIES);
    }

    public static String address(Keyed.Stream k, City city) {
        return city.name() + k.pick("road", ROADS) + (1 + k.bounded("road_no", 500)) + "號";
    }

    /** A telephone number that is not dialable, for a given area. */
    public static String phone(Keyed.Stream k, String field) {
        return "0200" + String.format("%06d", k.bounded(field, 1_000_000));
    }

    public static String email(Keyed.Stream k, String local) {
        return local + k.bounded("email_no", 10_000) + "@example.test";
    }
}
