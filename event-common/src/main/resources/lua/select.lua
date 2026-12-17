local remaining, winners, stream, status = unpack(KEYS)
local user, event = unpack(ARGV)
local function halt()
    redis.call('SET', status, 'HALTED')
    return {'UNSAFE'}
end
if not user or not user:match('^%d+$') or not event or not event:match('^%d+$') then
    return redis.error_reply('invalid id')
end
local state = redis.call('GET', status)
if not state then return {'NOT_OPEN'} end
local phase, run = state:match('^(%u+):(%w+)$')
if not run then return halt() end
if run ~= redis.call('INFO', 'server'):match('run_id:(%w+)') or phase == 'RECOVERING' then return {'UNSAFE'} end
if phase ~= 'OPEN' and phase ~= 'CLOSED' and phase ~= 'SEALED' then return halt() end
if redis.call('TYPE', KEYS[5]).ok ~= 'hash' then return halt() end
local config = redis.call('HMGET', KEYS[5], 'capacity', 'startsAt', 'endsAt', 'published')
local capacity, starts, ends = tonumber(config[1]), tonumber(config[2]), tonumber(config[3])
if not capacity or capacity < 1 or not starts or not ends or starts >= ends then return halt() end
local clock = redis.call('TIME')
local now = clock[1] * 1000 + math.floor(clock[2] / 1000)
if now < starts then return {'NOT_OPEN'} end
if now >= ends then return {'CLOSED'} end
local kind = redis.call('TYPE', winners).ok
if (kind ~= 'hash' and kind ~= 'none') or redis.call('TYPE', stream).ok ~= 'stream'
        or redis.call('TYPE', remaining).ok ~= 'string' then return halt() end
local n = redis.call('HLEN', winners)
if n > capacity or redis.call('GET', remaining) ~= tostring(capacity - n)
        or tonumber(config[4]) ~= n then return halt() end
local previous = redis.call('HGET', winners, user)
if previous then return {'EXISTING_WINNER',previous} end
if n == capacity then return {'SOLD_OUT'} end
if phase ~= 'OPEN' then return {'CLOSED'} end

local rank = tostring(n + 1)
local left = redis.pcall('DECR', remaining)
if type(left) ~= 'number' then return halt() end
local function restore()
    if redis.pcall('INCR', remaining) ~= capacity - n then return halt() end
    return halt()
end
local added = redis.pcall('HSET', winners, user, rank)
if type(added) == 'table' and added.err then return restore() end
if added ~= 1 then return halt() end
local entry = redis.pcall('XADD', stream, '*', 'eventId', event, 'userId', user, 'rank', rank)
if type(entry) == 'table' and entry.err then
    if redis.pcall('HDEL', winners, user) ~= 1 then return halt() end
    return restore()
end
local saved = redis.pcall('HSET', KEYS[5], 'published', rank, 'pending:' .. entry, user .. ':' .. rank)
if saved ~= 1 then return halt() end
local reply = {'NEW_WINNER',rank}
if left == 0 then
    reply[3], reply[4] = 'FULL', now - starts
end
if ARGV[3] == 'include-run-id' then reply[#reply+1] = run end
return reply
