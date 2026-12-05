package ch.hslu.blebooking.backend.common.paging;

import java.util.List;
import java.util.function.Function;

import org.springframework.data.domain.Page;

/**
 * One page of a list endpoint.
 *
 * @param items the entries of this page
 * @param total number of matching entries over all pages
 * @param page  zero-based page number
 * @param size  requested page size
 */
public record PageResult<T>(List<T> items, long total, int page, int size) {

	public PageResult {
		items = List.copyOf(items);
	}

	/** Maps a Spring Data page; {@code mapper} gets all entries of the page at once, e.g. for batch lookups. */
	public static <E, T> PageResult<T> of(Page<E> page, Function<List<E>, List<T>> mapper) {
		return new PageResult<>(mapper.apply(page.getContent()), page.getTotalElements(), page.getNumber(),
				page.getSize());
	}

}
