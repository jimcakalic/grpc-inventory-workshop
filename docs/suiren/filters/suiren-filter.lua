-- Pandoc Lua filter for Suiren book package
-- 1. Converts fenced code blocks with `listing="..."` into numbered .listing wrappers.
-- 2. Maps selected Div blocks (`prompt-contract`, `clinic`, `invariant`, `brief`, `hints`, `gate`) to styled callouts.
-- 3. Ensures heading identifiers are preserved for clickable internal links.

local listing_counter = 0

function CodeBlock(el)
  if FORMAT == "html5" then
    for index, class in ipairs(el.classes) do
      if class == "proto" then
        el.classes[index] = "protobuf"
      end
    end
    if not el.classes:includes("numberLines") then
      el.classes:insert("numberLines")
    end
  end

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
       or primary == "brief" or primary == "hints" or primary == "gate" then
      el.classes:insert("callout")
      el.classes:insert("callout-" .. primary)
      return el
    end
  end
  return el
end

local section_callouts = {
  ["Learning Objectives"] = "objectives",
  ["Recap"] = "recap",
  ["Check Your Intuition"] = "intuition",
  ["Verification Gate"] = "verification-gate"
}

local transform_section_blocks
local transform_nested_block

transform_nested_block = function(block)
  if block.t == "Div" or block.t == "BlockQuote" then
    block.content = transform_section_blocks(block.content)
  elseif block.t == "BulletList" or block.t == "OrderedList" then
    for index, item in ipairs(block.content) do
      block.content[index] = transform_section_blocks(item)
    end
  end
  return block
end

transform_section_blocks = function(blocks)
  local transformed = pandoc.Blocks({})
  local index = 1
  while index <= #blocks do
    local block = blocks[index]
    local section_class = nil
    if block.t == "Header" then
      local heading = pandoc.utils.stringify(block.content):gsub("^%s*(.-)%s*$", "%1")
      section_class = section_callouts[heading]
    end

    if section_class then
      local section = pandoc.Blocks({ block })
      local heading_level = block.level
      index = index + 1
      while index <= #blocks do
        local following = blocks[index]
        if following.t == "Header" and following.level <= heading_level then
          break
        end
        section:insert(transform_nested_block(following))
        index = index + 1
      end
      transformed:insert(pandoc.Div(
        section,
        pandoc.Attr("", { "section-callout", "section-callout-" .. section_class })
      ))
    else
      transformed:insert(transform_nested_block(block))
      index = index + 1
    end
  end
  return transformed
end

function Pandoc(document)
  if FORMAT ~= "html5" then
    return document
  end

  document.blocks = transform_section_blocks(document.blocks)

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
