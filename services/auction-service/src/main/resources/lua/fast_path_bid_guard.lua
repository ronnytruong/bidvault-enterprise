-- KEYS[1]: bid:idem:{idempotencyKey}
-- KEYS[2]: auction:meta:{auctionId}
-- ARGV[1]: bidderId
-- ARGV[2]: maxAmount (numeric string)
-- ARGV[3]: nowMs (epoch millis string)

local cached = redis.call('GET', KEYS[1])
if cached then
    return {'CACHED', cached}
end

local meta = redis.call('HMGET', KEYS[2], 'status', 'current_price', 'step_price', 'start_price', 'winner_id', 'end_time_ms')
local status = meta[1]
if not status then
    return {'CACHE_MISS', ''}
end

if status ~= 'ACTIVE' then
    return {'REJECT_NOT_ACTIVE', status}
end

local endMs = tonumber(meta[6])
local nowMs = tonumber(ARGV[3])
if endMs and nowMs > endMs then
    return {'REJECT_EXPIRED', tostring(endMs)}
end

local maxAmount = tonumber(ARGV[2])
if not maxAmount or maxAmount <= 0 then
    return {'REJECT_BID_TOO_LOW', '0'}
end

local winnerId = meta[5]
local epsilon = 0.000001
if not winnerId or winnerId == '' then
    local startPrice = tonumber(meta[4])
    if startPrice and (maxAmount + epsilon) < startPrice then
        return {'REJECT_BID_TOO_LOW', tostring(startPrice)}
    end
elseif winnerId ~= ARGV[1] then
    local currentPrice = tonumber(meta[2])
    local stepPrice = tonumber(meta[3])
    if currentPrice and stepPrice and (maxAmount + epsilon) < (currentPrice + stepPrice) then
        return {'REJECT_BID_TOO_LOW', tostring(currentPrice + stepPrice)}
    end
end

return {'PASS', ''}
