package io.github.bartal.cards.risk;

/** What happened in one shop in the last 10 to 20 minutes, before this payment. Shows robots that test stolen cards. */
public record ShopActivity(long payments, long tiny) {
    public static final ShopActivity NONE = new ShopActivity(0, 0);
    public static final long SLICE = 10 * Features.MINUTE;
}
