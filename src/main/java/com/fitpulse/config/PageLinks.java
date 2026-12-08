package com.fitpulse.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Links for the shared pager (fragments/pager.html): the current address with only "page" changed,
 * so every filter (search, muscle, city, status ...) is kept.
 */
@Component("pageLinks")
public class PageLinks {

    /** The current page address with page={number} (0-based). */
    public String href(int number) {
        return ServletUriComponentsBuilder.fromCurrentRequest()
                .replaceQueryParam("page", number)
                .build().toUriString().replaceFirst("^[a-z]+://[^/]+", "");
    }

    /** The current path without the query, for the page selector form. */
    public String path() {
        return ServletUriComponentsBuilder.fromCurrentRequestUri().replaceQuery(null)
                .build().toUriString().replaceFirst("^[a-z]+://[^/]+", "");
    }

    /** The current query parameters except "page", for the hidden fields of the page selector form. */
    public List<Map.Entry<String, String>> otherParams() {
        var result = new ArrayList<Map.Entry<String, String>>();
        var attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servlet)) return result;
        HttpServletRequest request = servlet.getRequest();
        request.getParameterMap().forEach((name, values) -> {
            if (name.equals("page") || name.equals("_csrf")) return;
            for (String value : values) result.add(Map.entry(name, value));
        });
        return result;
    }
}
