-- Layout only: allocate room to descriptive columns without changing content.

-- Table text is set in TeX Gyre Heros at 8.97 bp on a line of 476.2 bp,
-- with 6 bp of padding on each side of a column border.
local FONT_SIZE = 8.97
local LINE_WIDTH = 476.2
local PADDING = 12.05
local STEP = 4
-- Advance widths of TeX Gyre Heros (the metrics of Helvetica), per 1000 em.
local GLYPH = {
  [' ']=278, ['!']=278, ['"']=355, ['#']=556, ['$']=556, ['%']=889,
  ['&']=667, ["'"]=191, ['(']=333, [')']=333, ['*']=389, ['+']=584,
  [',']=278, ['-']=333, ['.']=278, ['/']=278, ['0']=556, ['1']=556,
  ['2']=556, ['3']=556, ['4']=556, ['5']=556, ['6']=556, ['7']=556,
  ['8']=556, ['9']=556, [':']=278, [';']=278, ['<']=584, ['=']=584,
  ['>']=584, ['?']=556, ['@']=1015, ['A']=667, ['B']=667, ['C']=722,
  ['D']=722, ['E']=667, ['F']=611, ['G']=778, ['H']=722, ['I']=278,
  ['J']=500, ['K']=667, ['L']=556, ['M']=833, ['N']=722, ['O']=778,
  ['P']=667, ['Q']=778, ['R']=722, ['S']=667, ['T']=611, ['U']=722,
  ['V']=667, ['W']=944, ['X']=667, ['Y']=667, ['Z']=611, ['[']=278,
  ['\\']=278, [']']=278, ['^']=469, ['_']=556, ['`']=333, ['a']=556,
  ['b']=556, ['c']=500, ['d']=556, ['e']=556, ['f']=278, ['g']=556,
  ['h']=556, ['i']=222, ['j']=222, ['k']=500, ['l']=222, ['m']=833,
  ['n']=556, ['o']=556, ['p']=556, ['q']=556, ['r']=333, ['s']=500,
  ['t']=278, ['u']=556, ['v']=500, ['w']=722, ['x']=500, ['y']=500,
  ['z']=500, ['{']=334, ['|']=260, ['}']=334, ['~']=584,
}
local OTHER_GLYPH = 556
-- TeX Gyre Cursor is scaled to 0.95 and has fixed-width glyphs of 600.
local CODE_GLYPH = 570

local function text_width(text, glyph)
  local width = 0
  for _, code in utf8.codes(text) do
    width = width + (glyph or GLYPH[utf8.char(code)] or OTHER_GLYPH)
  end
  return width * FONT_SIZE / 1000
end

local SPACE = text_width(' ')

local function rows_of(tbl)
  local rows = {}
  for _, row in ipairs(tbl.head.rows) do rows[#rows + 1] = row end
  for _, body in ipairs(tbl.bodies) do
    for _, row in ipairs(body.body) do rows[#rows + 1] = row end
  end
  return rows
end

-- Widths of the words of a cell. Code is set in the monospaced font, and a
-- long code word may break at its separators, so it counts in short pieces.
local function word_widths(blocks)
  local words, glued = {}, false
  local function add(width)
    if glued then words[#words] = words[#words] + width else words[#words + 1] = width end
  end
  pandoc.Blocks(blocks):walk({
    Str = function(str) add(text_width(str.text)); glued = true end,
    Space = function() glued = false end,
    SoftBreak = function() glued = false end,
    LineBreak = function() glued = false end,
    Code = function(code)
      for part in code.text:gsub('([/_.(),:;=-])', '%1 '):gmatch('%S+') do
        add(text_width(part, CODE_GLYPH)); glued = false
      end
    end,
  })
  return words
end

-- Number of lines a cell needs at a column width, wrapped word by word.
local function line_count(words, width)
  local lines, used = 1, 0
  for _, word in ipairs(words) do
    if used == 0 then
      used = word
    elseif used + SPACE + word <= width then
      used = used + SPACE + word
    else
      lines, used = lines + 1, word
    end
    if word > width then lines = lines + math.ceil(word / width) - 1 end
  end
  return lines
end

-- Height of the table in lines: every row is as high as its highest cell.
-- Fewer lines in total breaks the tie between equally high tables.
local function table_cost(cells, widths)
  local cost = 0
  for _, row in ipairs(cells) do
    local highest, all = 1, 0
    for col, words in pairs(row) do
      local lines = line_count(words, widths[col])
      highest, all = math.max(highest, lines), all + lines
    end
    cost = cost + highest + all * 0.01
  end
  return cost
end

-- Start every column at its longest word, then give the remaining width,
-- step by step, to the column that saves the most lines per point.
local function auto_widths(tbl)
  local n = #tbl.colspecs
  if n < 2 then return nil end
  local cells, widths, longest, minimum = {}, {}, {}, {}
  for i = 1, n do widths[i], longest[i] = STEP, STEP end
  for _, row in ipairs(rows_of(tbl)) do
    local entry, col = {}, 1
    for _, cell in ipairs(row.cells) do
      if cell.col_span == 1 and col <= n then
        local words, length = word_widths(cell.contents), 0
        for _, word in ipairs(words) do
          widths[col] = math.max(widths[col], math.min(word, 90) + 1)
          length = length + word + SPACE
        end
        longest[col] = math.max(longest[col], length + 1)
        entry[col] = words
      end
      col = col + cell.col_span
    end
    cells[#cells + 1] = entry
  end
  local rest = LINE_WIDTH - PADDING * (n - 1)
  for i = 1, n do rest, minimum[i] = rest - widths[i], widths[i] end
  local cost = table_cost(cells, widths)
  while rest >= STEP do
    local best, best_gain, best_size
    for i = 1, n do
      local size = STEP
      while size <= rest and widths[i] < longest[i] do
        widths[i] = widths[i] + size
        local gain = (cost - table_cost(cells, widths)) / size
        widths[i] = widths[i] - size
        if gain > 1e-9 and (not best or gain > best_gain) then
          best, best_gain, best_size = i, gain, size
        end
        size = size + STEP
      end
    end
    if not best then break end
    widths[best] = widths[best] + best_size
    rest = rest - best_size
    cost = table_cost(cells, widths)
  end
  -- Moving width from one column to another can still save lines.
  local moved = true
  while moved do
    moved = false
    for from = 1, n do
      for to = 1, n do
        if from ~= to and widths[from] - STEP >= minimum[from] then
          for size = STEP, widths[from] - minimum[from], STEP do
            widths[from], widths[to] = widths[from] - size, widths[to] + size
            local new_cost = table_cost(cells, widths)
            if new_cost < cost - 1e-9 then
              cost, moved = new_cost, true
              break
            end
            widths[from], widths[to] = widths[from] + size, widths[to] - size
          end
        end
      end
    end
  end
  -- Space that saves no line is shared by all columns, in proportion.
  local total = 0
  for i = 1, n do total = total + widths[i] end
  local shares = {}
  for i = 1, n do shares[i] = widths[i] / total end
  return shares
end

function Table(tbl)
  if FORMAT ~= 'latex' then return nil end
  local cells = tbl.head.rows[1] and tbl.head.rows[1].cells
  if not cells then return nil end
  local names = {}
  for _, cell in ipairs(cells) do names[#names + 1] = pandoc.utils.stringify(cell.contents) end
  local key = table.concat(names, '|')
  local widths
  if key == 'ID|Requirement|Priority|Version' then widths = {0.14, 0.66, 0.10, 0.10}
  elseif key == 'ID|Expected result|Source|Evidence or verification|Status' then widths = {0.08, 0.33, 0.14, 0.35, 0.10}
  elseif key == 'Epic ID|Title|Description and intended outcome|Requirement IDs|Status' then widths = {0.08, 0.20, 0.39, 0.23, 0.10}
  elseif names[1] == 'Qty' and #names == 5 then widths = {0.06, 0.36, 0.09, 0.09, 0.40}
  elseif key == 'Method|Path|Body / Note' then widths = {0.10, 0.42, 0.48}
  elseif names[1] == 'Endpoint' then widths = {0.50, 0.14, 0.12, 0.12, 0.12}
  elseif key == 'Module|Responsibility|Classes and dependencies' then widths = {0.16, 0.46, 0.38}
  elseif key == 'Element|Description' then widths = {0.28, 0.72}
  elseif key == 'Topic|Source statements to reconcile' or key == 'Topic|Documentation and repository evidence' then widths = {0.22, 0.78}
  elseif key == 'Where it fails|Result|What the app does' then widths = {0.48, 0.12, 0.40}
  elseif key == 'Level|What is tested|Tools' then widths = {0.16, 0.59, 0.25}
  elseif key == 'Area|Required by the assignment' then widths = {0.26, 0.74}
  elseif key == 'Decision|Reason' then widths = {0.34, 0.66}
  elseif key == 'Question|Alternatives|Decision and reason' then widths = {0.18, 0.24, 0.58}
  elseif key == 'Status|Meaning' then widths = {0.18, 0.82}
  elseif key == 'Spike|Topic|Result documented in' then widths = {0.14, 0.40, 0.46}
  elseif key == 'Question from Chapter 2|Answer of the project' then widths = {0.42, 0.58}
  elseif key == 'Identified risk|Mitigation|Accepted residual risk' then widths = {0.30, 0.36, 0.34}
  elseif names[1] == 'Criterion' and names[2] == 'Weight' then
    -- weighted decision matrix: criterion column wide, alternatives share the rest
    local n = #names - 2
    widths = {0.30, 0.08}
    for i = 1, n do widths[#widths + 1] = 0.62 / n end
  end
  widths = widths or auto_widths(tbl)
  if widths then
    for i, width in ipairs(widths) do tbl.colspecs[i][2] = width end
    return tbl
  end
end

function Blocks(blocks)
  if FORMAT ~= 'latex' then return nil end
  -- A heading directly followed by a heading of the same or a higher level is
  -- an empty section. LaTeX keeps consecutive headings together, so long runs
  -- of empty sections cannot break across pages. Add a break point after them.
  local out = pandoc.List()
  for i, block in ipairs(blocks) do
    out:insert(block)
    local nextBlock = blocks[i + 1]
    if block.t == 'Header' and nextBlock and nextBlock.t == 'Header'
        and nextBlock.level <= block.level then
      out:insert(pandoc.RawBlock('latex', '\\leavevmode\\par'))
    end
  end
  return out
end

function Code(code)
  if FORMAT ~= 'latex' or #code.text < 12 then return nil end
  -- Permit wrapping long identifiers/paths while preserving their exact text.
  local parts = {}
  local segmented = code.text:gsub('(%l)(%u)', '%1\1%2'):gsub('([/_.(),:;=-])', '%1\1')
  for part in segmented:gmatch('[^\1]+') do
    local escaped = pandoc.write(pandoc.Pandoc({pandoc.Plain({pandoc.Code(part)})}), 'latex'):gsub('\n$', '')
    parts[#parts + 1] = escaped
  end
  return pandoc.RawInline('latex', table.concat(parts, '\\allowbreak{}'))
end

function Image(img)
  if FORMAT ~= 'latex' then return nil end
  -- These original 72 dpi exports contain large blank top/bottom margins.
  -- Trim only at typesetting time; keep every source/export byte unchanged.
  local trims = {
    ['mobile-core-classes.png'] = '0bp 520bp 0bp 524bp',
    ['mobile-communication-classes.png'] = '0bp 577bp 0bp 579bp',
    ['mobile-token-classes.png'] = '0bp 477bp 0bp 483bp',
  }
  local trim = trims[pandoc.path.filename(img.src)]
  if img.attributes.detail == 'operations' then trim = '670bp 740bp 914bp 580bp' end
  if not trim then return nil end
  local width = (tonumber((img.attributes.width or '100%'):match('([%d.]+)%%')) or 100) / 100
  return pandoc.RawInline('latex', '\\includegraphics[trim=' .. trim .. ',clip,width=' .. width ..
    '\\linewidth,height=0.85\\textheight,keepaspectratio]{\\detokenize{' .. img.src:gsub('\\', '/') .. '}}')
end

function Strong(strong)
  if FORMAT ~= 'latex' then return nil end
  local text = pandoc.utils.stringify(strong)
  if not text:match('^[%a%d]+$') or #text < 20 then return nil end
  -- Split camel-case catalogue labels at word boundaries, without printed hyphens.
  local wrapped = text:gsub('(%l)(%u)', '%1\\allowbreak{}%2')
  return pandoc.RawInline('latex', '\\textbf{' .. wrapped .. '}')
end
