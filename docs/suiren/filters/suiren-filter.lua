-- Pandoc Lua filter for Suiren book package
-- 1. Converts fenced code blocks with `listing="..."` into numbered .listing wrappers.
-- 2. Maps Div blocks (`prompt-contract`, `clinic`, `invariant`, `brief`, `hints`, `gate`) to styled callouts.
-- 3. Ensures heading identifiers are preserved for clickable internal links.

local listing_counter = 0

function CodeBlock(el)
  local caption = el.attributes["listing"]
  if caption and caption ~= "" then
    listing_counter = listing_counter + 1
    local id = el.identifier ~= "" and el.identifier or ("lst-" .. listing_counter)
    local cap_html = pandoc.RawBlock(
      "html",
      string.format('<div class="listing" id="%s"><div class="listing-caption" data-listing="%d">%s</div>', id, listing_counter, caption)
    )
    local end_html = pandoc.RawBlock("html", "</div>")
    el.attributes["listing"] = nil
    return { cap_html, el, end_html }
  end
  return el
end

function Div(el)
  local classes = el.classes
  if #classes > 0 then
    local primary = classes[1]
    if primary == "prompt-contract" or primary == "clinic" or primary == "invariant"
       or primary == "lecture" or primary == "brief" or primary == "hints" or primary == "gate" then
      el.classes:insert("callout")
      el.classes:insert("callout-" .. primary)
      return el
    end
  end
  return el
end

function Pandoc(document)
  if FORMAT ~= "html5" then
    return document
  end

  local partOneFoundationsIndex = nil
  for index, block in ipairs(document.blocks) do
    if block.t == "Header" and block.level == 1
       and pandoc.utils.stringify(block.content):match("^Part I Foundations:") then
      partOneFoundationsIndex = index
      break
    end
  end

  if partOneFoundationsIndex == nil then
    return document
  end

  local frontMatter = pandoc.Blocks({})
  local mainMatter = pandoc.Blocks({})
  for index, block in ipairs(document.blocks) do
    if index < partOneFoundationsIndex then
      frontMatter:insert(block)
    else
      mainMatter:insert(block)
    end
  end

  local sections = pandoc.Blocks({})
  sections:insert(pandoc.Div(frontMatter, pandoc.Attr("", { "front-matter" })))
  sections:insert(pandoc.Div(mainMatter, pandoc.Attr("", { "main-matter" })))
  document.blocks = sections
  return document
end
