-- Underline authored links in the PDF without changing Markdown or TOC entries.
function Link(link)
  if FORMAT ~= "latex" then
    return nil
  end
  -- Bare URLs, e.g. in the reference list, stay plain so that they can break across lines.
  if pandoc.utils.stringify(link.content) == link.target then
    return nil
  end
  link.content:insert(1, pandoc.RawInline("latex", "\\uline{"))
  link.content:insert(pandoc.RawInline("latex", "}"))
  return link
end
