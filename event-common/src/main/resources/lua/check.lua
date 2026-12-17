local state = redis.call('GET', KEYS[4])
local run = redis.call('INFO','server'):match('run_id:(%w+)')
if redis.call('HEXISTS', KEYS[5], 'published') ~= 1 then return 'UNSAFE' end
if not state or not run or not state:find(':' .. run .. '$') then return 'UNSAFE' end
local phase = state:match('^(%u+):')
if phase == 'OPEN' then
    local ends = tonumber(redis.call('HGET', KEYS[5], 'endsAt'))
    if not ends then return 'UNSAFE' end
    local clock = redis.call('TIME')
    if clock[1] * 1000 + math.floor(clock[2] / 1000) >= ends then return 'CLOSED' end
end
return phase
