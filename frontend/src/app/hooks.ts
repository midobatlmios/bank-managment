import { useDispatch, useSelector } from 'react-redux'
import type { AppDispatch, RootState } from './store'

// The same hooks as react-redux, but they know our state's shape, so TypeScript checks
// every useAppSelector(state => state....) for us. Use these instead of the plain ones.
export const useAppDispatch = useDispatch.withTypes<AppDispatch>()
export const useAppSelector = useSelector.withTypes<RootState>()
