package io.github.yourimartin.gatewai.replay;

/**
 * A request the dataset describes that was never sent, and why: a conversation
 * stops when a turn gets no text to follow, and an item whose play broke stops
 * there. Counted in the report, never hidden by a smaller denominator.
 *
 * @param itemIndex the item's position in the dataset, from 0
 * @param itemId    the item's id
 * @param step      the turn that was not sent ({@code 2}, {@code 3}…), or {@code 1} for a whole item
 * @param category  the item's category
 * @param judgment  the item's judgment when the request not sent was the judged one; null otherwise
 * @param reason    why, in words
 */
record NotSent(int itemIndex, String itemId, String step, String category, DatasetItem.Judgment judgment,
               String reason) {
}
