package community.propwash.tweaks;

import com.google.common.collect.MapMaker;
import io.netty.buffer.ByteBufUtil;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BookContent;
import net.minecraft.world.item.component.ContainerComponent;
import net.minecraft.world.item.component.TypedEntityData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps books small enough that no amount of them makes a packet too big to send ("chunk ban": a few
 * shulker boxes of full books kick everyone who gets them). At most 16 KB of book text per item,
 * counting the books inside it; no books into shulker boxes or bundles (they would add up the same way).
 * Pages past the limit are cut. Items are checked before they are sent to a player (BookMenuMixin,
 * BookEntityMixin, BookFrameMixin), when a container loads (BookLoadMixin, BookPotMixin) and when a
 * book is written (BookEditMixin).
 */
public final class BookLimits {
    public static final int MAX_BYTES = 16 * 1024;
    private static final Logger LOG = LoggerFactory.getLogger("tweaks");
    /** Components already found fine (they never change), by identity, so they aren't measured every tick. */
    private static final Set<Object> FINE = Collections.newSetFromMap(new MapMaker().weakKeys().makeMap());

    private BookLimits() {
    }

    public static boolean isBook(Item item) {
        return item == Items.WRITTEN_BOOK || item == Items.WRITABLE_BOOK;
    }

    /** Cuts the book text in the stack down to the limit, in place; true if it was over. */
    public static boolean clean(ItemStack stack) {
        if (stack.isEmpty() || isFine(stack)) {
            return false;
        }
        boolean cut = clean(stack, new int[] {MAX_BYTES});
        if (cut) {
            LOG.info("Cut book text over {} bytes in {}", MAX_BYTES, stack);
        }
        remember(stack.get(DataComponents.WRITTEN_BOOK_CONTENT));
        remember(stack.get(DataComponents.WRITABLE_BOOK_CONTENT));
        remember(stack.get(DataComponents.CONTAINER));
        remember(stack.get(DataComponents.BUNDLE_CONTENTS));
        remember(stack.get(DataComponents.BLOCK_ENTITY_DATA));
        remember(stack.get(DataComponents.ENTITY_DATA));
        return cut;
    }

    /** Cleans everything a menu is about to send. */
    public static void clean(AbstractContainerMenu menu) {
        for (Slot slot : menu.slots) {
            if (clean(slot.getItem())) {
                slot.setChanged();
            }
        }
        clean(menu.getCarried());
    }

    /** The first pages that fit in the limit. */
    public static List<String> fitting(List<String> pages) {
        int left = MAX_BYTES;
        List<String> kept = new ArrayList<>();
        for (String page : pages) {
            // As the component will measure: a signed page is a text component, literal{...}.
            left -= bytes(page) + 16;
            if (left < 0) {
                break;
            }
            kept.add(page);
        }
        return kept;
    }

    private static void remember(Object component) {
        if (component != null) {
            FINE.add(component);
        }
    }

    private static boolean isFine(ItemStack stack) {
        return fine(stack.get(DataComponents.WRITTEN_BOOK_CONTENT)) && fine(stack.get(DataComponents.WRITABLE_BOOK_CONTENT))
                && fine(stack.get(DataComponents.CONTAINER)) && fine(stack.get(DataComponents.BUNDLE_CONTENTS))
                && fine(stack.get(DataComponents.BLOCK_ENTITY_DATA)) && fine(stack.get(DataComponents.ENTITY_DATA));
    }

    private static boolean fine(Object component) {
        return component == null || FINE.contains(component);
    }

    private static boolean clean(ItemStack stack, int[] left) {
        boolean cut = cutPages(stack, DataComponents.WRITTEN_BOOK_CONTENT, left);
        cut |= cutPages(stack, DataComponents.WRITABLE_BOOK_CONTENT, left);
        cut |= cleanContents(stack, DataComponents.CONTAINER, left);
        cut |= cleanContents(stack, DataComponents.BUNDLE_CONTENTS, left);
        cut |= dropData(stack, DataComponents.BLOCK_ENTITY_DATA, left);
        cut |= dropData(stack, DataComponents.ENTITY_DATA, left);
        return cut;
    }

    private static <P, T extends BookContent<P, T>> boolean cutPages(ItemStack stack, DataComponentType<T> type, int[] left) {
        T book = stack.get(type);
        if (book == null) {
            return false;
        }
        List<Filterable<P>> kept = new ArrayList<>();
        for (Filterable<P> page : book.pages()) {
            // toString, not the plain text: hover texts and the like count too.
            int size = bytes(page.raw().toString()) + page.filtered().map(text -> bytes(text.toString())).orElse(0);
            if (size > left[0]) {
                left[0] = 0;
                break;
            }
            left[0] -= size;
            kept.add(page);
        }
        if (kept.size() == book.pages().size()) {
            return false;
        }
        stack.set(type, book.withReplacedPages(List.copyOf(kept)));
        return true;
    }

    private static <T extends ContainerComponent<T>> boolean cleanContents(ItemStack stack, DataComponentType<T> type, int[] left) {
        T contents = stack.get(type);
        if (contents == null) {
            return false;
        }
        boolean cut = false;
        List<ItemStack> items = contents.itemCopies().toList();
        for (ItemStack item : items) {
            cut |= !item.isEmpty() && clean(item, left);
        }
        if (cut) {
            stack.set(type, contents.copyWithContents(items.stream()));
        }
        return cut;
    }

    /** Block or entity data holding books over the limit goes as a whole. */
    private static <I> boolean dropData(ItemStack stack, DataComponentType<TypedEntityData<I>> type, int[] left) {
        TypedEntityData<I> data = stack.get(type);
        if (data == null) {
            return false;
        }
        String text = data.getUnsafe().toString();
        if (!text.contains("book_content")) {
            return false;
        }
        int size = bytes(text);
        if (size <= left[0]) {
            left[0] -= size;
            return false;
        }
        left[0] = 0;
        stack.remove(type);
        return true;
    }

    private static int bytes(String text) {
        return ByteBufUtil.utf8Bytes(text);
    }
}
